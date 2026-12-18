use std::collections::HashMap;
use std::fs::File;
use std::ops::Range;
use std::path::Path;
use std::sync::Arc;

use half::{bf16, f16};
use memmap2::Mmap;
use serde::Deserialize;

use crate::HaasError;

const FORMAT_ID: &str = "haas-ja-redux-v1";

#[derive(Debug, Deserialize)]
struct TensorInfo {
    dtype: String,
    shape: Vec<usize>,
    data_offsets: [usize; 2],
}

/// How a packed matrix stores its codes: row-major over the whole matrix, with one FP16 scale per group.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Packing {
    /// Five base-3 digits (`code + 1`, least significant first) per byte.
    Ternary,
    /// Two nibbles (`code + 8`, low nibble first) per byte.
    Q4,
}

impl Packing {
    fn from_spec(kind: &str) -> Option<Self> {
        match kind {
            "ternary" => Some(Self::Ternary),
            "q4" => Some(Self::Q4),
            _ => None,
        }
    }

    pub const fn group(self) -> usize {
        match self {
            Self::Ternary => 32,
            Self::Q4 => 64,
        }
    }

    const fn packed_bytes(self, elements: usize) -> usize {
        match self {
            Self::Ternary => elements.div_ceil(5),
            Self::Q4 => elements / 2,
        }
    }
}

#[derive(Debug, Clone)]
pub struct PackedMatrixRef {
    pub packing: Packing,
    pub packed_range: Range<usize>,
    pub scale_range: Range<usize>,
    pub out_dim: usize,
    pub in_dim: usize,
}

#[derive(Debug, Clone)]
pub struct Int8Matrix {
    pub data: Vec<i8>,
    pub scales: Vec<f32>,
    pub out_dim: usize,
    pub in_dim: usize,
}

pub struct SafetensorsArchive {
    mmap: Arc<Mmap>,
    data_start: usize,
    tensors: HashMap<String, TensorInfo>,
    specs: HashMap<String, (String, usize, Vec<usize>)>,
}

impl SafetensorsArchive {
    pub fn open(path: impl AsRef<Path>) -> Result<Self, HaasError> {
        let file = File::open(path.as_ref())?;
        // Safety: The weight file is opened read-only and never mutated while mapped.
        let mmap = Arc::new(unsafe { Mmap::map(&file)? });
        if mmap.len() < 8 {
            return Err(HaasError::InvalidFormat(
                "File smaller than safetensors header".into(),
            ));
        }
        let header_len = u64::from_le_bytes(mmap[..8].try_into().unwrap()) as usize;
        let data_start = 8usize
            .checked_add(header_len)
            .ok_or_else(|| HaasError::InvalidFormat("Header length overflow".into()))?;
        if data_start > mmap.len() {
            return Err(HaasError::InvalidFormat(
                "Safetensors header exceeds file length".into(),
            ));
        }

        let header_json: serde_json::Value = serde_json::from_slice(&mmap[8..data_start])
            .map_err(|e| HaasError::InvalidFormat(format!("Invalid header JSON: {e}")))?;
        let obj = header_json
            .as_object()
            .ok_or_else(|| HaasError::InvalidFormat("Header must be a JSON object".into()))?;

        let meta = obj
            .get("__metadata__")
            .and_then(|v| v.as_object())
            .ok_or_else(|| HaasError::InvalidFormat("Missing __metadata__".into()))?;
        let format = meta.get("format").and_then(|v| v.as_str()).unwrap_or("");
        if format != FORMAT_ID {
            return Err(HaasError::InvalidFormat(format!(
                "Unsupported format: {format}"
            )));
        }

        let spec_str = meta
            .get("spec")
            .and_then(|v| v.as_str())
            .ok_or_else(|| HaasError::InvalidFormat("Missing spec metadata".into()))?;
        let specs: HashMap<String, (String, usize, Vec<usize>)> = serde_json::from_str(spec_str)
            .map_err(|e| HaasError::InvalidFormat(format!("Invalid spec JSON: {e}")))?;

        let data_len = mmap.len() - data_start;
        let mut tensors = HashMap::with_capacity(obj.len());
        for (name, val) in obj {
            if name == "__metadata__" {
                continue;
            }
            let info: TensorInfo = serde_json::from_value(val.clone())
                .map_err(|e| HaasError::InvalidFormat(format!("Bad tensor entry {name}: {e}")))?;
            if info.data_offsets[0] > info.data_offsets[1] || info.data_offsets[1] > data_len {
                return Err(HaasError::InvalidFormat(format!(
                    "Out-of-bounds tensor {name}"
                )));
            }
            tensors.insert(name.clone(), info);
        }

        Ok(Self {
            mmap,
            data_start,
            tensors,
            specs,
        })
    }

    pub fn mmap(&self) -> Arc<Mmap> {
        Arc::clone(&self.mmap)
    }

    fn tensor_range(&self, name: &str) -> Result<(&TensorInfo, Range<usize>), HaasError> {
        let info = self
            .tensors
            .get(name)
            .ok_or_else(|| HaasError::MissingTensor(name.to_string()))?;
        let start = self.data_start + info.data_offsets[0];
        let end = self.data_start + info.data_offsets[1];
        Ok((info, start..end))
    }

    pub fn vocab_bytes(&self) -> Result<&[u8], HaasError> {
        let (info, range) = self.tensor_range("vocab")?;
        if info.dtype != "U8" {
            return Err(HaasError::InvalidFormat(format!(
                "Unexpected vocab dtype {}",
                info.dtype
            )));
        }
        Ok(&self.mmap[range])
    }

    pub fn load_bf16_vec(&self, name: &str) -> Result<(Vec<f32>, Vec<usize>), HaasError> {
        let (info, range) = self.tensor_range(name)?;
        if info.dtype != "BF16" {
            return Err(HaasError::InvalidFormat(format!(
                "Expected BF16 for {name}, got {}",
                info.dtype
            )));
        }
        let bytes = &self.mmap[range];
        if !bytes.len().is_multiple_of(2) {
            return Err(HaasError::InvalidFormat(format!(
                "Odd byte length for {name}"
            )));
        }
        let mut out = Vec::with_capacity(bytes.len() / 2);
        for chunk in bytes.as_chunks::<2>().0 {
            out.push(bf16::from_le_bytes([chunk[0], chunk[1]]).to_f32());
        }
        Ok((out, info.shape.clone()))
    }

    pub fn load_packed_ref(&self, name: &str) -> Result<PackedMatrixRef, HaasError> {
        let (kind, width, shape) = self
            .specs
            .get(name)
            .ok_or_else(|| HaasError::MissingTensor(format!("spec for {name}")))?;
        let packing = Packing::from_spec(kind).ok_or_else(|| {
            HaasError::InvalidFormat(format!("Unsupported packing {kind} for {name}"))
        })?;
        if shape.len() < 2 {
            return Err(HaasError::InvalidFormat(format!(
                "Bad {kind} shape for {name}"
            )));
        }
        let out_dim = shape[0];
        let in_dim: usize = shape[1..].iter().product();
        let group = packing.group();
        if *width != group || in_dim == 0 || in_dim > 4096 || !in_dim.is_multiple_of(group) {
            return Err(HaasError::InvalidFormat(format!(
                "Unsupported {kind} shape: in_dim {in_dim}, group {width} for {name}"
            )));
        }
        let (p_info, packed_range) = self.tensor_range(name)?;
        let (s_info, scale_range) = self.tensor_range(&format!("{name}_scale"))?;
        if p_info.dtype != "U8" || s_info.dtype != "F16" {
            return Err(HaasError::InvalidFormat(format!(
                "Unexpected dtypes for {kind} {name}: {}/{}",
                p_info.dtype, s_info.dtype
            )));
        }
        let elements = out_dim.checked_mul(in_dim).ok_or_else(|| {
            HaasError::InvalidFormat(format!("Oversized {kind} matrix for {name}"))
        })?;
        if packed_range.len() != packing.packed_bytes(elements)
            || scale_range.len() != elements / group * 2
        {
            return Err(HaasError::InvalidFormat(format!(
                "Unexpected payload size for {name}"
            )));
        }
        Ok(PackedMatrixRef {
            packing,
            packed_range,
            scale_range,
            out_dim,
            in_dim,
        })
    }

    pub fn load_int8_matrix(&self, name: &str) -> Result<Int8Matrix, HaasError> {
        let (kind, width, shape) = self
            .specs
            .get(name)
            .ok_or_else(|| HaasError::MissingTensor(format!("spec for {name}")))?;
        if kind != "int8" || shape.len() != 2 || shape[1] != *width {
            return Err(HaasError::InvalidFormat(format!(
                "Invalid int8 spec for {name}"
            )));
        }
        let (d_info, d_range) = self.tensor_range(name)?;
        let (s_info, s_range) = self.tensor_range(&format!("{name}_scale"))?;
        if d_info.dtype != "I8" || s_info.dtype != "F16" {
            return Err(HaasError::InvalidFormat(format!(
                "Unexpected int8 dtypes for {name}: {}/{}",
                d_info.dtype, s_info.dtype
            )));
        }
        let out_dim = shape[0];
        let in_dim = shape[1];
        let raw_data = &self.mmap[d_range];
        let raw_scales = &self.mmap[s_range];
        if raw_data.len() != out_dim * in_dim || raw_scales.len() != out_dim * 2 {
            return Err(HaasError::InvalidFormat(format!(
                "Unexpected int8 size for {name}"
            )));
        }
        let data: Vec<i8> = raw_data.iter().map(|&b| b as i8).collect();
        let scales: Vec<f32> = raw_scales
            .as_chunks::<2>()
            .0
            .iter()
            .map(|c| f16::from_le_bytes([c[0], c[1]]).to_f32())
            .collect();
        Ok(Int8Matrix {
            data,
            scales,
            out_dim,
            in_dim,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ternary::packed_linear;

    fn write_q4_archive(path: &Path, spec_width: usize) {
        let spec = serde_json::json!({"w": ["q4", spec_width, [2, 64]]}).to_string();
        let header = serde_json::json!({
            "__metadata__": {"format": FORMAT_ID, "spec": spec},
            "w": {"dtype": "U8", "shape": [64], "data_offsets": [0, 64]},
            "w_scale": {"dtype": "F16", "shape": [2], "data_offsets": [64, 68]},
        })
        .to_string();
        let mut file = (header.len() as u64).to_le_bytes().to_vec();
        file.extend_from_slice(header.as_bytes());
        // Row 0 bytes hold the code pair (7, 1), row 1 bytes hold (0, -8).
        file.extend_from_slice(&[0x9F; 32]);
        file.extend_from_slice(&[0x08; 32]);
        file.extend_from_slice(&f16::from_f32(0.5).to_le_bytes());
        file.extend_from_slice(&f16::from_f32(-0.25).to_le_bytes());
        std::fs::write(path, file).unwrap();
    }

    #[test]
    fn q4_matrix_loads_by_rows_and_mismatched_group_is_rejected() {
        let dir = std::env::temp_dir();
        let good = dir.join(format!("haas-q4-{}.safetensors", std::process::id()));
        let bad = dir.join(format!("haas-q4-g32-{}.safetensors", std::process::id()));
        write_q4_archive(&good, 64);
        write_q4_archive(&bad, 32);

        let ar = SafetensorsArchive::open(&good).unwrap();
        let w = ar.load_packed_ref("w").unwrap();
        assert_eq!((w.packing, w.out_dim, w.in_dim), (Packing::Q4, 2, 64));
        let mut out = [0.0f32; 2];
        packed_linear(&ar.mmap(), &w, &[1.0; 64], 1, &mut out);
        assert_eq!(out, [(7.0 + 1.0) * 32.0 * 0.5, -8.0 * 32.0 * -0.25]);

        let bad_ar = SafetensorsArchive::open(&bad).unwrap();
        assert!(matches!(
            bad_ar.load_packed_ref("w"),
            Err(HaasError::InvalidFormat(_))
        ));

        drop((ar, bad_ar));
        std::fs::remove_file(good).unwrap();
        std::fs::remove_file(bad).unwrap();
    }
}
