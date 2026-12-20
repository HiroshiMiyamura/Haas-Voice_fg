use std::path::PathBuf;
use std::process;
use std::time::Instant;

use haas_core::{audio::read_wav_mono_16k, HaasModel};

struct MemoryStats {
    rss_mib: f64,
    peak_mib: f64,
}

#[cfg(windows)]
fn process_memory() -> MemoryStats {
    #[repr(C)]
    struct ProcessMemoryCounters {
        cb: u32,
        page_fault_count: u32,
        peak_working_set_size: usize,
        working_set_size: usize,
        quota_peak_paged_pool_usage: usize,
        quota_paged_pool_usage: usize,
        quota_peak_non_paged_pool_usage: usize,
        quota_non_paged_pool_usage: usize,
        pagefile_usage: usize,
        peak_pagefile_usage: usize,
    }

    #[link(name = "kernel32")]
    extern "system" {
        fn GetCurrentProcess() -> *mut std::ffi::c_void;
        fn K32GetProcessMemoryInfo(
            process: *mut std::ffi::c_void,
            counters: *mut ProcessMemoryCounters,
            cb: u32,
        ) -> i32;
    }

    let mut pmc = std::mem::MaybeUninit::<ProcessMemoryCounters>::zeroed();
    let cb = std::mem::size_of::<ProcessMemoryCounters>() as u32;
    unsafe {
        (*pmc.as_mut_ptr()).cb = cb;
        if K32GetProcessMemoryInfo(GetCurrentProcess(), pmc.as_mut_ptr(), cb) != 0 {
            let pmc = pmc.assume_init();
            return MemoryStats {
                rss_mib: (pmc.working_set_size as f64) / (1024.0 * 1024.0),
                peak_mib: (pmc.peak_working_set_size as f64) / (1024.0 * 1024.0),
            };
        }
    }
    MemoryStats {
        rss_mib: 0.0,
        peak_mib: 0.0,
    }
}

#[cfg(not(windows))]
fn process_memory() -> MemoryStats {
    let mut rss_mib = 0.0;
    let mut peak_mib = 0.0;
    if let Ok(status) = std::fs::read_to_string("/proc/self/status") {
        for line in status.lines() {
            if let Some(rest) = line.strip_prefix("VmRSS:") {
                if let Some(kb) = rest
                    .split_whitespace()
                    .next()
                    .and_then(|s| s.parse::<f64>().ok())
                {
                    rss_mib = kb / 1024.0;
                }
            } else if let Some(rest) = line.strip_prefix("VmHWM:") {
                if let Some(kb) = rest
                    .split_whitespace()
                    .next()
                    .and_then(|s| s.parse::<f64>().ok())
                {
                    peak_mib = kb / 1024.0;
                }
            }
        }
    }
    MemoryStats { rss_mib, peak_mib }
}

fn usage() -> ! {
    eprintln!("Usage: haas-cli --model <haas-ja-ternary.safetensors|haas-ja-q4.safetensors> [--threads N] [--runs N] <audio.wav>...");
    process::exit(2);
}

fn main() {
    let mut args = std::env::args().skip(1);
    let mut model_path: Option<PathBuf> = None;
    let mut threads: Option<usize> = None;
    let mut runs: usize = 1;
    let mut wavs: Vec<PathBuf> = Vec::new();

    while let Some(arg) = args.next() {
        match arg.as_str() {
            "--model" => {
                model_path = Some(PathBuf::from(args.next().unwrap_or_else(|| usage())));
            }
            "--threads" => {
                threads = Some(
                    args.next()
                        .unwrap_or_else(|| usage())
                        .parse()
                        .unwrap_or_else(|_| usage()),
                );
            }
            "--runs" => {
                runs = args
                    .next()
                    .unwrap_or_else(|| usage())
                    .parse()
                    .unwrap_or_else(|_| usage());
            }
            "-h" | "--help" => usage(),
            _ => wavs.push(PathBuf::from(arg)),
        }
    }

    let model_path = model_path.unwrap_or_else(|| usage());
    if wavs.is_empty() {
        usage();
    }

    if let Some(t) = threads {
        let _ = rayon::ThreadPoolBuilder::new()
            .num_threads(t)
            .build_global();
    }

    let load_start = Instant::now();
    let model = match HaasModel::load(&model_path) {
        Ok(m) => m,
        Err(e) => {
            eprintln!("Failed to load model: {e}");
            process::exit(1);
        }
    };
    let load_ms = load_start.elapsed().as_secs_f64() * 1000.0;
    let mem_load = process_memory();
    eprintln!(
        "Loaded {} in {:.1} ms | threads={} | RSS {:.1} MiB (peak {:.1} MiB)",
        model_path.display(),
        load_ms,
        rayon::current_num_threads(),
        mem_load.rss_mib,
        mem_load.peak_mib
    );

    if runs > 1 {
        let wave = read_wav_mono_16k(&wavs[0]).expect("Failed to read WAV for benchmark");
        let _ = model.transcribe_pcm16k(&wave).expect("Warm-up failed");
        let mut times = Vec::with_capacity(runs);
        let mut last_res = None;
        for _ in 0..runs {
            let res = model
                .transcribe_pcm16k(&wave)
                .expect("Benchmark run failed");
            times.push(res.elapsed_ms);
            last_res = Some(res);
        }
        times.sort_by(|a, b| a.partial_cmp(b).unwrap());
        let median_ms = times[times.len() / 2];
        let audio_sec = (wave.len() as f64) / 16_000.0;
        let median_rtf = audio_sec / (median_ms / 1000.0);
        let mem_bench = process_memory();
        eprintln!(
            "Benchmark ({runs} runs after warm-up, {:.2} s audio): median {:.1} ms ({:.1}x RT), min {:.1} ms, max {:.1} ms | RSS {:.1} MiB (peak {:.1} MiB)",
            audio_sec, median_ms, median_rtf, times[0], times[times.len() - 1], mem_bench.rss_mib, mem_bench.peak_mib
        );
        if let Some(res) = last_res {
            println!(
                "{} => {}",
                wavs[0].file_name().unwrap_or_default().to_string_lossy(),
                res.text
            );
        }
        return;
    }

    for wav in &wavs {
        match model.transcribe_wav(wav) {
            Ok(res) => {
                let mem = process_memory();
                let name = wav.file_name().unwrap_or_default().to_string_lossy();
                println!("{name} => {}", res.text);
                eprintln!(
                    "  [{name}] {:.2} s audio in {:.1} ms ({:.1}x RT) | RSS {:.1} MiB (peak {:.1} MiB)",
                    res.audio_seconds, res.elapsed_ms, res.rtf_x, mem.rss_mib, mem.peak_mib
                );
            }
            Err(e) => {
                eprintln!("Error transcribing {}: {e}", wav.display());
                process::exit(1);
            }
        }
    }
}
