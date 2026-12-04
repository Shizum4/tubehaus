import { $t } from "./i18n.js";
import { lib, settings, local, toast, esc, thumb, PUBLIC } from "./util.js";
import { player, navigate, dialog, queue } from "./core.js";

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

let active, separate, shared, claim = 0, devices = [];
let live = false, snapshot = "", waitingFor = "";
let shouldPlay = true, pending = null, commandTail = Promise.resolve();
const following = () => receiving() && live && !separate && active && active !== deviceId;
const send = (body) => lib("cast/send", { method: "POST", body });
function remoteState() {
  if (!following() || !shared) return null;
  const st = pending && performance.now() < pending.until ? pending.shown : shared;
  return { ...st, position: st.position + (st.playing ? (performance.now() - st.seen) / 1000 : 0) };
}

function updateControls() {
  const state = remoteState();
  player.setIcons();
  player.paintProgress();
  player.on.connectChanged?.();
  if (state) player.root.style.setProperty("--connect-cover", `url("${thumb(state.id)}")`);
}

const command = (type, fields = {}) => {
  const current = remoteState();
  if (!current) return false;
  const shown = { ...current, seen: performance.now() };
  if (type === "play" || type === "pause") shown.playing = type === "play";
  if (type === "seek") shown.position = fields.position;
  if (type === "open") Object.assign(shown, { id: fields.id, position: fields.position, playing: true, duration: 0 });
  if (type === "previous" || type === "next") shown.position = 0;
  if (type === "next" && shown.next) shown.id = shown.next;
  const change = { type, prior: shared, shown, until: performance.now() + 8000 };
  pending = change;
  updateControls();
  const to = active;
  commandTail = commandTail.then(() => send({ from: deviceId, to, cmd: { type, ...fields } })).catch((e) => {
    if (pending === change) { pending = null; updateControls(); }
    toast(e.message);
  });
  setTimeout(() => {
    if (pending === change) { pending = null; updateControls(); }
  }, 8000);
  return true;
};

export function remoteOpen(url, upcoming = []) {
  if (!following() || url.pathname !== "/watch" || url.searchParams.has("party")) return false;
  const id = url.searchParams.get("v");
  if (!/^[\w-]{11}$/.test(id || "")) return false;
  return command("open", { id, position: Number(url.searchParams.get("t")) || 0, queue: upcoming });
}

player.connectCommand = command;
player.connectState = remoteState;
export const connectFollowing = following;

function openShared(st, upcoming) {
  waitingFor = st.id;
  shouldPlay = st.playing;
  const existing = new Map(queue.get().map((item) => [item.id, item]));
  const next = upcoming.filter((id) => id !== st.id);
  queue.set(next.length ? [st.id, ...next].map((id) => existing.get(id) || { id, title: id }) : []);
  navigate(`/watch?v=${st.id}${next.length ? "&list=QUEUE" : ""}&t=${st.position || 0}`, { connect: true, replace: true });
}

function merge(d) {
  const oldClaim = claim, wasFollowing = following();
  live = true;
  active = d.active;
  separate = d.separate;
  shared = d.state ? { ...d.state, seen: performance.now(), hasNext: Boolean(d.state.next || d.queue?.some((id) => id !== d.state.id)) } : null;
  claim = d.claim;
  devices = d.devices || [];
  if (claim !== oldClaim || wasFollowing !== following()) snapshot = "";
  if (pending && (!following() || !shared || shared.id !== pending.prior.id || claim !== oldClaim ||
    (["play", "pause"].includes(pending.type) && shared.playing === pending.shown.playing && shared.playing !== pending.prior.playing) ||
    (["seek", "previous"].includes(pending.type) && Math.abs(shared.position - pending.shown.position) < 2))) pending = null;
  if (following() && shared) {
    if (!player.root.classList.contains("connect-cover")) player.showConnectCover(player.info);
    if (player.info?.videoId !== shared.id && waitingFor !== shared.id) openShared(shared, d.queue);
  } else if (shared && (wasFollowing || (active === deviceId && !separate && claim !== oldClaim))) {
    openShared(wasFollowing && separate ? { ...shared, playing: false } : shared, d.queue);
  }
  for (const c of d.cmds || []) {
    if (c.type === "open") openShared({ ...c, playing: true }, c.queue);
    else if (c.type === "pause") player.video.pause();
    else if (c.type === "play") player.play();
    else if (c.type === "seek") player.seek(c.position, false, true);
    else if (c.type === "next") player.on.next?.();
    else if (c.type === "previous") player.on.prev?.();
  }
  updateControls();
}

export function connectAutoplay(id) {
  return !following() && (waitingFor !== id || shouldPlay);
}

export function connectPending(id) {
  return waitingFor === id;
}

export function connectLoaded(id) {
  if (waitingFor === id) waitingFor = "";
}

export function startReceiver() {
  if (PUBLIC || !receiving() || startReceiver.running) return;
  startReceiver.running = true;
  const poll = async () => {
    let since = -1;
    while (receiving()) {
      try {
        const q = new URLSearchParams({ id: deviceId, shared: 1, since, name: deviceName(), tv: isTVPage() ? "1" : "0" });
        const d = await lib("cast/wait?" + q, { quiet: true });
        if (!receiving()) break;
        since = d.seq;
        merge(d);
      } catch {
        live = false;
        waitingFor = "";
        snapshot = "";
        since = -1;
        await new Promise((resolve) => setTimeout(resolve, 2000));
      }
    }
    live = false;
    player.setIcons();
    startReceiver.running = false;
  };
  const publish = async () => {
    while (receiving()) {
      await new Promise((resolve) => setTimeout(resolve, 750));
      if (!receiving() || !live || following() || waitingFor) continue;
      const id = player.info?.videoId;
      if (!id && active !== deviceId) continue;
      const q = (player.connectQueue?.() || queue.get()).map((item) => item.id).slice(0, 100);
      const position = Math.floor(player.video.currentTime || 0);
      const playing = !!id && !player.video.paused;
      const duration = Math.trunc(player.video.duration || player.info?.lengthSeconds || 0);
      const next = player.next?.id;
      const key = JSON.stringify([id, duration, next, playing, q, playing ? Math.floor(position / 3) : position]);
      if (key === snapshot) continue;
      try {
        await send({ id: deviceId, claim, state: { id, position, playing, duration, next }, queue: q });
        snapshot = key;
      } catch { snapshot = ""; }
    }
  };
  poll();
  publish();
}

export async function castTo() {
  if (!receiving()) {
    settings.castReceive = true;
    startReceiver();
  }
  let info = {};
  try { info = await lib("cast/devices", { quiet: true }); }
  catch (e) { return toast(e.message); }
  const list = (info.devices || []).filter((dev) => dev.shared && dev.id !== deviceId);
  if (info.active && info.active !== deviceId) list.unshift({ id: deviceId, name: "This device" });
  const where = info.devices?.find((dev) => dev.id === info.active)?.name;
  const { box, close } = dialog(`<div class="dh"><b>Hikari Connect</b><button aria-label="Close" data-close>×</button></div>
    <div class="connect-devices">
    <p>${where ? esc("Playing on " + where) : "Open Hikari Connect on another device to share playback."}</p>
    <button class="pill" data-pick ${list.length ? "" : "disabled"}>Move playback to</button>
    <button class="pill" data-split>${info.separate ? "Reconnect" : "Watch separately"}</button>
    <div data-devices hidden>${list.map((dev, i) => `<button class="pill" data-move="${i}">${esc(dev.name)}</button>`).join("")}</div>
    </div>`, { cls: "narrow" });
  const doSend = async (body) => {
    try { await send({ from: deviceId, ...body }); close(); }
    catch (e) { toast(e.message); }
  };
  box.querySelector("[data-pick]").onclick = () => { box.querySelector("[data-devices]").hidden = !box.querySelector("[data-devices]").hidden; };
  box.querySelectorAll("[data-move]").forEach((b) => b.onclick = () => doSend({ to: list[+b.dataset.move].id, cmd: { type: "transfer" } }));
  box.querySelector("[data-split]").onclick = () => doSend({ cmd: { type: "mode", separate: !info.separate } });
}
