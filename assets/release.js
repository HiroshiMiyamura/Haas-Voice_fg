"use strict";

const link = document.getElementById("apk");
const apkUrl = link.href;
const message = document.getElementById("release-message");
const get = (field) => document.querySelector(`[data-release="${field}"]`).textContent.trim();

function checkRelease(manifest) {
  if (manifest && (manifest.status === undefined || manifest.status === "available")
      && manifest.versionCode === Number(link.dataset.versionCode)
      && "v" + manifest.versionName === get("version")
      && manifest.sha256 === get("sha256")
      && manifest.size === Number(get("bytes").replace(/[^0-9]/g, ""))
      && new URL(apkUrl).pathname.endsWith(`/download/${get("version")}/Haas-Voice-Android.apk`)) {
    link.href = apkUrl;
    link.removeAttribute("aria-disabled");
    return;
  }
  link.hidden = true;
  message.textContent = manifest?.status === "suspended"
    ? "APK の配布を停止しています。インストールしないでください。"
    : "配布情報を確認できません。時間をおいてページを読み直してください。";
  message.hidden = false;
}

link.removeAttribute("href");
link.setAttribute("aria-disabled", "true");
const controller = new AbortController();
const timeout = setTimeout(() => controller.abort(), 10000);
fetch("release.json", { cache: "no-store", signal: controller.signal })
  .then((response) => response.ok ? response.json() : null)
  .then(checkRelease)
  .catch(() => checkRelease(null))
  .finally(() => clearTimeout(timeout));
