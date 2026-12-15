"use strict";

const SEMVER = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;
const SHA256 = /^[0-9a-f]{64}$/;
const APK_LIMIT = 64 * 1024 * 1024;

function describeRelease(raw) {
  const text = {};
  if (!raw || typeof raw !== "object") return text;
  if (typeof raw.versionName === "string" && SEMVER.test(raw.versionName)) {
    text.version = `v${raw.versionName}`;
  }
  if (Number.isSafeInteger(raw.size) && raw.size > 0 && raw.size <= APK_LIMIT) {
    const megabytes = raw.size / 1e6;
    text.size = `約${Math.max(1, Math.round(megabytes))} MB`;
    text.bytes = `${megabytes.toFixed(1)} MB（${raw.size.toLocaleString("ja-JP")} バイト）`;
  }
  if (typeof raw.sha256 === "string" && SHA256.test(raw.sha256)) {
    text.sha256 = raw.sha256;
  }
  return text;
}

function showRelease(text) {
  for (const node of document.querySelectorAll("[data-release]")) {
    const value = text[node.dataset.release];
    if (value) node.textContent = value;
    const row = node.closest("[data-release-row]");
    if (row) row.hidden = !value;
  }
  const list = document.querySelector("[data-release-list]");
  if (list) list.hidden = !list.querySelector("[data-release-row]:not([hidden])");
}

fetch("release.json", { cache: "no-cache" })
  .then((response) => (response.ok ? response.json() : null))
  .then((raw) => showRelease(describeRelease(raw)))
  .catch(() => {});
