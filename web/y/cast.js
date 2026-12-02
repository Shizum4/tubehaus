// "Send to TV": the receiving screen (a TV) waits on the server, the sender (a phone) posts commands.
// No Chromecast needed - only our own server.
import { $t } from "./i18n.js";
import { lib, settings, local, toast, esc } from "./util.js";
import { player, navigate, dialog, known, queue } from "./core.js";

const UA = navigator.userAgent;
export const deviceId = local.get("devId", null) || (() => {
  const id = (crypto.randomUUID ? crypto.randomUUID() : Math.random().toString(36).slice(2) + Date.now().toString(36)).replace(/[^\w-]/g, "");
  local.set("devId", id);
  return id;
})();
export function deviceName() {
  if (settings.deviceName && settings.deviceName.trim()) return settings.deviceName.trim().slice(0, 40);
  if (document.documentElement.classList.contains("tv")) return "TV";
  if (/iPad/.test(UA) || (/Macintosh/.test(UA) && navigator.maxTouchPoints > 1)) return $t("아이패드");
  if (/iPhone|Android.*Mobile/.test(UA)) return $t("폰");
  return $t("컴퓨터");
}
const isTVPage = () => document.documentElement.classList.contains("tv");
export const receiving = () => isTVPage() || !!settings.castReceive;

// ---------------------------------------------------------------- receiving side
let running = false;
export function startReceiver() {
  if (running || !receiving()) return;
  running = true;
  let since = -1, fails = 0;
  const loop = async () => {
    if (!receiving()) { running = false; return; }
    try {
      const q = new URLSearchParams({ id: deviceId, since, name: deviceName(), tv: isTVPage() ? "1" : "0" });
      if (player.info?.videoId) {
        q.set("video", player.info.videoId);
        q.set("position", Math.floor(player.video.currentTime || 0));
      }
      const r = await fetch(`/api/p/yt/cast/wait?${q}`, { credentials: "same-origin", cache: "no-store" });
      if (r.status === 401) { running = false; return; }     // session expired: start again after the next login
      const d = await r.json();
      since = d.seq;
      fails = 0;
      for (const c of d.cmds || []) run(c.cmd, c.from);
    } catch { fails++; await new Promise((ok) => setTimeout(ok, Math.min(30000, 2000 * fails))); }
    loop();
  };
  loop();
}
function run(cmd, from) {
  if (cmd.type === "play") {
    if (Array.isArray(cmd.queue)) {
      queue.set([cmd.id, ...cmd.queue].map((id) => known.get(id) || { id, title: id }));
    }
    const sameVideo = player.info?.videoId === cmd.id;
    const url = `/watch?v=${cmd.id}${cmd.t ? `&t=${cmd.t}` : ""}${cmd.list ? `&list=${encodeURIComponent(cmd.list)}` : ""}`;
    if (sameVideo) { player.seek(cmd.t || 0); player.play(); }
    else navigate(url);
    toast(`${$t("📱 {0}에서 보낸 영상을 재생해요", from || $t("다른 기기"))}`);
    // if autoplay with sound was blocked after the page change, leave it (one OK on the remote starts it)
    setTimeout(() => { if (player.info?.videoId === cmd.id) player.play(); }, 1500);
  } else if (cmd.type === "toggle") player.toggle();
  else if (cmd.type === "seek") player.seek(cmd.d || 0, true);
  else if (cmd.type === "stop") player.video.pause();
}

// ---------------------------------------------------------------- sending side
export async function castTo(v, upcoming) {
  let list = [];
  try { list = (await lib("cast/devices", { quiet: true })).devices.filter((d) => d.id !== deviceId); } catch { }
  list.sort((a, b) => b.tv - a.tv);
  const move = async (dev, separate) => {
    const here = player.info?.videoId === v.id;
    const t = here ? Math.floor(player.video.currentTime) : 0;
    const items = queue.get();
    const at = items.findIndex((item) => item.id === v.id);
    const cmd = { type: "play", id: v.id, t };
    if (here) cmd.queue = (upcoming || (at < 0 ? [] : items.slice(at + 1))).map((item) => item.id).slice(0, 100);
    try {
      await lib("cast/send", { method: "POST", body: { to: dev.id, from: deviceName(), cmd } });
    } catch (e) { toast(e.message); return; }
    if (!separate && here && player.info?.videoId === v.id) player.video.pause();
    remote(dev);
  };
  const { box, close } = dialog(`<div class="dh"><b>Hikari Connect</b><button aria-label="Close" data-close>×</button></div>
    <div class="connect-devices">${receiving() ? "" : '<button class="pill" data-receive>Receive on this device</button>'}
    ${list.length ? list.map((dev, i) => `<section><b>${esc(dev.name)}</b><div>
      <button class="pill" data-connect="${i}" data-mode="move">Move to device</button>
      <button class="pill" data-connect="${i}" data-mode="separate">Watch separately</button>
      ${dev.now?.id ? `<button class="pill" data-connect="${i}" data-mode="here">Move here</button>` : ""}
    </div></section>`).join("") : "<p>Open Hikari and enable reception on another device connected to this server.</p>"}</div>`, { cls: "narrow" });
  box.querySelector("[data-receive]")?.addEventListener("click", (event) => {
    settings.castReceive = true;
    startReceiver();
    event.currentTarget.remove();
  });
  box.querySelectorAll("[data-connect]").forEach((button) => button.onclick = async () => {
    const dev = list[Number(button.dataset.connect)];
    close();
    if (button.dataset.mode !== "here") return move(dev, button.dataset.mode === "separate");
    try {
      await lib("cast/send", { method: "POST", body: { to: dev.id, from: deviceName(), cmd: { type: "stop" } } });
      run({ type: "play", id: dev.now.id, t: dev.now.position }, dev.name);
    } catch (e) { toast(e.message); }
  });
}
// after sending: a toast that can pause / resume the TV
function remote(dev) {
  const send = (cmd) => lib("cast/send", { method: "POST", body: { to: dev.id, from: deviceName(), cmd } }).catch((e) => toast(e.message));
  toast(`${$t("📺 {0}에서 재생해요", dev.name)}`, $t("정지 / 재생"), () => { send({ type: "toggle" }); setTimeout(() => remote(dev), 300); }, 12000);
}
