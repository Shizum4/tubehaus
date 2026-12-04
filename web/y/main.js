import { updateTabs, livePage, reelsPage, communityPage } from "./integrations.js";
// Entry point: header (search, notifications, account), side menu, routes, global shortcuts
import { $, $$, esc, icon, api, lib, settings, local, toast, thumb, normVideo, ago, modeReady, PUBLIC, siteName, pickName, LINKS, GUEST, toGate, dropCache, ACCENTS } from "./util.js";
import { dialog } from "./core.js";
import { player, routes, state, loadLib, navigate, render, renderGuideSubs, popup, mi, keysDialog, initCardHover, markRestore, saveScroll, known, videoMenu, pageCleanup } from "./core.js";
import * as P from "./pages.js";
import * as MU from "./music.js";
import { watch, initMini, dockMini, stopPlayer } from "./watch.js";
import { initTV } from "./tv.js";
import { initDeArrow } from "./dearrow.js";
import { initAvatars } from "./avatars.js";
import { startReceiver, deviceName } from "./cast.js";
import { $t, LANG, LANGS, LOCALE, REGION, translateDom, langLabel } from "./i18n.js";

// static text of index.html in the interface language
translateDom(document.body);
document.title = "Hikari";
// the instance's own name and menu links (HT_NAME, HT_LINKS), once the server has said them
modeReady.then(() => {
  document.title = siteName();
  for (const a of document.querySelectorAll(".logo[aria-label]")) a.setAttribute("aria-label", siteName());
  if (!LINKS.length) return;
  const sec = document.createElement("div");
  sec.className = "g-sec g-links";
  sec.innerHTML = LINKS.map((l) => `<a href="${esc(l.url)}" class="gi"${/\.apk$/i.test(l.url) ? " download" : ""}>${icon(/\.apk$/i.test(l.url) ? "download" : "open", "duo")}<span>${esc(pickName(l.name))}</span></a>`).join("");
  const set = document.querySelector('#guide [data-r="settings"]')?.closest(".g-sec");
  if (set) set.before(sec);
});

// ---------------------------------------------------------------- routes (same URLs as YouTube)
routes.push(
  [/^\/$/, P.home, { name: "home" }],
  [/^\/watch$/, watch, { name: "watch" }],
  [/^\/results$/, P.search, { name: "search" }],
  [/^\/(channel\/UC[\w-]{22}|@[^/]+|c\/[^/]+|user\/[^/]+)(\/(videos|streams|playlists|community|search|featured))?\/?$/, P.channel, { name: "channel" }],
  [/^\/playlist$/, P.playlist, { name: "playlist" }],
  [/^\/feed\/subscriptions$/, P.subscriptions, { name: "subs" }],
  [/^\/feed\/live$/, livePage, { name: "live" }],
  [/^\/feed\/reels$/, reelsPage, { name: "reels" }],
  [/^\/feed\/community$/, communityPage, { name: "community" }],
  [/^\/feed\/history$/, P.history, { name: "history" }],
  [/^\/feed\/(you|library)$/, P.you, { name: "you" }],
  [/^\/feed\/playlists$/, P.playlists, { name: "playlists" }],
  [/^\/feed\/saved$/, P.saved, { name: "saved" }],
  [/^\/feed\/channels$/, P.channelsMgr, { name: "channels" }],
  [/^\/feed\/trending$/, P.trending, { name: "trending" }],
  [/^\/feed\/music\/?$/, MU.musicHome, { name: "music" }],
  [/^\/feed\/music\/search$/, MU.musicSearch, { name: "music" }],
  [/^\/feed\/music\/album\/([\w-]{8,80})$/, MU.musicAlbum, { name: "music" }],
  [/^\/feed\/music\/artist\/(UC[\w-]{22})$/, MU.musicArtist, { name: "music" }],
  [/^\/hashtag\/([^/]+)$/, P.hashtag, { name: "search" }],
  [/^\/settings$/, P.settingsPage, { name: "settings" }],
);

// ---------------------------------------------------------------- theme
function applyTheme() {
  // following the system: the light or dark theme picked for it (#78)
  const stored = settings.theme;
  const amoled = stored === "amoled";
  const dark = amoled || stored === "dark" || stored === "spatial" ||
    (stored === "system" && matchMedia("(prefers-color-scheme: dark)").matches);
  document.documentElement.classList.toggle("amoled", amoled);
  document.documentElement.dataset.theme = dark ? "dark" : "light";
  document.documentElement.dataset.look = "1";
  const color = ACCENTS.find(([id]) => id === settings.accentName) || ACCENTS[0];
  document.documentElement.style.setProperty("--hi-accent", color[dark ? 3 : 2]);
  $('meta[name="theme-color"]').content = amoled ? "#000000" : dark ? "#171413" : "#fbfaf9";
}
applyTheme();
matchMedia("(prefers-color-scheme: light)").addEventListener("change", applyTheme);
addEventListener("settings", (e) => { if (e.detail === "accentName" || e.detail === "theme" || e.detail === "themeLight" || e.detail === "themeDark" || e.detail === "look") applyTheme(); });

const applyMotion = () => { document.documentElement.dataset.motion = settings.motion; };
applyMotion();
addEventListener("settings", (e) => { if (e.detail === "motion") applyMotion(); });

// ---------------------------------------------------------------- link interception (no page reloads)
function openVideoMenu(menu, point) {
  const ctx = menu.closest("[data-ctx]")?.dataset || {};
  const video = known.get(menu.dataset.menu);
  if (!video) return false;
  videoMenu(menu, video, { home: ctx.ctx === "home", hist: ctx.ctx === "hist", pl: ctx.pl || null }, point);
  return true;
}
document.addEventListener("contextmenu", (e) => {
  const point = e.clientX || e.clientY ? { x: e.clientX, y: e.clientY } : undefined;
  const menu = e.target.closest(".card[data-vid]")?.querySelector("[data-menu]");
  if (menu && openVideoMenu(menu, point)) e.preventDefault();
  else if (state.route === "watch" && player.mode !== "mini" && player.root.contains(e.target)) {
    const more = $(".w-actions .more");
    if (!more) return;
    e.preventDefault();
    e.stopPropagation();
    more.dispatchEvent(new CustomEvent("player-context", { detail: point }));
  }
}, true);
document.addEventListener("click", (e) => {
  const menu = e.target.closest("[data-menu]");
  if (menu && openVideoMenu(menu)) {
    e.preventDefault();
    e.stopPropagation();
    return;
  }
  const sb = e.target.closest("[data-subbtn]");
  if (sb) {
    e.preventDefault();
    import("./core.js").then(({ setSub, isSub }) => {
      const cid = sb.dataset.subbtn;
      if (isSub(cid)) {
        popup(sb, mi("unsub", "close", $t("구독 취소")), (a) => { if (a === "unsub") setSub(cid, sb.dataset.name, sb.dataset.thumb, false); }, { align: "left" });
      } else setSub(cid, sb.dataset.name, sb.dataset.thumb, true);
    });
    return;
  }
  const a = e.target.closest("a[href]");
  if (!a || a.target === "_blank" || e.ctrlKey || e.metaKey || e.shiftKey || e.button !== 0 || a.hasAttribute("download")) return;
  const u = new URL(a.href, location.href);
  if (u.origin !== location.origin) return;
  if (!routes.some(([re]) => re.test(u.pathname))) return;   // leave Invidious' own pages (/login etc.) alone
  e.preventDefault();
  if (u.pathname + u.search === location.pathname + location.search && state.route !== "watch") { scrollTo({ top: 0, behavior: "smooth" }); return; }
  navigate(u.pathname + u.search + u.hash);
});
addEventListener("popstate", () => { markRestore(); render(); });
history.scrollRestoration = "manual";
addEventListener("beforeunload", saveScroll);

// leaving the watch page moves the player into the mini player (before the page is cleared)
routes.forEach((r) => {
  if (r[2]?.name !== "watch") return;
  const fn = r[1];
  r[1] = async (page, m, alive) => {
    pageCleanup.push(() => dockMini());
    return fn(page, m, alive);
  };
});

// ---------------------------------------------------------------- header: search
const q = $("#q"), sugg = $("#sugg"), form = $("#sform");
let sTimer, sIdx = -1, sItems = [];
function showSugg(items, hist = false) {
  sItems = items;
  sIdx = -1;
  if (!items.length) { sugg.hidden = true; return; }
  sugg.innerHTML = items.map((s, i) => `<div class="sg" data-i="${i}">${icon(hist ? "history" : "search")}<span>${esc(s)}</span>${hist ? `<button class="sg-x" data-x="${esc(s)}">${$t("삭제")}</button>` : ""}</div>`).join("");
  sugg.hidden = false;
}
q.addEventListener("input", () => {
  clearTimeout(sTimer);
  const v = q.value.trim();
  $(".sclear").hidden = !q.value;
  if (!v) return showSugg(local.get("sh", []).slice(0, 12), true);
  sTimer = setTimeout(async () => {
    try {
      const r = await api(`/api/v1/search/suggestions?q=${encodeURIComponent(v)}&hl=ko&gl=KR`, { ttl: 300000 });
      // a late answer must not reopen the list after Enter or after leaving the box
      if (q.value.trim() === v && document.activeElement === q) showSugg(r.suggestions || []);
    } catch { }
  }, 120);
});
q.addEventListener("focus", () => { document.body.classList.add("searching"); if (!q.value.trim()) showSugg(local.get("sh", []).slice(0, 12), true); else q.dispatchEvent(new Event("input")); });
q.addEventListener("blur", () => setTimeout(() => { sugg.hidden = true; document.body.classList.remove("searching"); }, 150));
q.addEventListener("keydown", (e) => {
  if (sugg.hidden || !sItems.length) return;
  if (e.key === "ArrowDown" || e.key === "ArrowUp") {
    e.preventDefault();
    sIdx = (sIdx + (e.key === "ArrowDown" ? 1 : -1) + sItems.length + 1) % (sItems.length + 1) - (0);
    if (sIdx >= sItems.length) sIdx = -1;
    $$(".sg", sugg).forEach((x, i) => x.classList.toggle("on", i === sIdx));
    if (sIdx >= 0) q.value = sItems[sIdx];
  }
  if (e.key === "Escape") { sugg.hidden = true; q.blur(); }
});
sugg.addEventListener("mousedown", (e) => {
  e.preventDefault();
  const x = e.target.closest("[data-x]");
  if (x) { local.set("sh", local.get("sh", []).filter((s) => s !== x.dataset.x)); showSugg(local.get("sh", []).slice(0, 12), true); return; }
  const it = e.target.closest(".sg");
  if (!it) return;
  q.value = sItems[+it.dataset.i];
  doSearch();
});
form.addEventListener("submit", (e) => { e.preventDefault(); doSearch(); });
$(".sclear").onclick = () => { q.value = ""; q.focus(); $(".sclear").hidden = true; };
function doSearch() {
  const v = q.value.trim();
  if (!v) return;
  clearTimeout(sTimer);
  sugg.hidden = true;
  q.blur();
  document.body.classList.remove("msearch");
  // pasting a YouTube link opens that video directly
  if (/youtube\.com\/shorts\//i.test(v)) return toast("Hikari plays regular videos.");
  const m = v.match(/(?:youtu\.be\/|v=|live\/)([\w-]{11})/);
  if (m) return navigate(`/watch?v=${m[1]}`);
  const pl = v.match(/[?&]list=([\w-]+)/);
  if (pl) return navigate(`/playlist?list=${pl[1]}`);
  navigate(`/results?search_query=${encodeURIComponent(v)}`);
}
// voice search (Chrome / Edge / Safari)
const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
if (!SR) $("#voice").hidden = true;
$("#voice").onclick = () => {
  const r = new SR();
  r.lang = LOCALE;
  r.interimResults = true;
  const { box, close } = (() => { const m = $("#modal"); m.innerHTML = `<div class="dlg voice"><div class="v-text">${$t("듣고 있어요...")}</div><div class="v-mic">${icon("mic")}</div></div>`; m.className = "show"; m.onclick = () => { r.abort(); m.className = ""; }; return { box: m.firstElementChild, close: () => (m.className = "") }; })();
  r.onresult = (e) => {
    const t = [...e.results].map((x) => x[0].transcript).join("");
    box.querySelector(".v-text").textContent = t;
    if (e.results[e.results.length - 1].isFinal) { close(); q.value = t; doSearch(); }
  };
  r.onerror = () => { box.querySelector(".v-text").textContent = $t("다시 말씀해 주세요"); setTimeout(close, 1200); };
  r.onend = () => setTimeout(close, 800);
  r.start();
};
$("#msearch").onclick = () => { document.body.classList.add("msearch"); q.focus(); };
$("#mback").onclick = () => { document.body.classList.remove("msearch"); q.blur(); };

// ---------------------------------------------------------------- things switched off in Settings, titles in your language
const applyHidden = () => {
  document.documentElement.classList.toggle("no-music", !!settings.hideMusic);
  document.documentElement.classList.toggle("no-logo", !!settings.hideLogo);
  document.documentElement.classList.toggle("no-subs", !!settings.hideSubscriptions);
  document.documentElement.classList.toggle("no-notifications", !!settings.hideNotifications);
};
modeReady.then(updateTabs);
addEventListener("settings", (e) => {
  if (["tabOrder", "hideMusic", "hideSubscriptions", "twitchEnabled", "instagramEnabled", "communityEnabled"].includes(e.detail)) {
    modeReady.then(updateTabs);
  }
});
applyHidden();
addEventListener("settings", (e) => { if (["hideMusic", "hideLogo", "hideSubscriptions", "hideNotifications"].includes(e.detail)) applyHidden(); });
// its own file: it needs regular expressions older TV browsers don't have, and those just go without it
modeReady.then((pub) => { if (!pub) import("./titletr.js").then((m) => m.startTitleTr()).catch(() => { }); });

// ---------------------------------------------------------------- side menu
// installed as an app there is no browser bar: back and forward sit at the top of the side menu
if (navigator.standalone || ["standalone", "minimal-ui", "window-controls-overlay"].some((m) => matchMedia(`(display-mode: ${m})`).matches)) document.documentElement.classList.add("installed");
$("#gback").onclick = () => history.back();
$("#gfwd").onclick = () => history.forward();
if (window.navigation && "canGoForward" in navigation) {
  // dimmed when there is nowhere to go (browsers without the Navigation API leave both lit)
  const lit = () => { $("#gback").disabled = !navigation.canGoBack; $("#gfwd").disabled = !navigation.canGoForward; };
  navigation.addEventListener("currententrychange", lit);
  lit();
}
const desktopGuide = matchMedia("(min-width: 960px)");
function setGuide(open, animate = true) {
  document.body.classList.toggle("guide-motion", animate);
  document.body.classList.toggle("guide-open", open);
  $("#guideBtn").setAttribute("aria-expanded", String(open));
  $("#guide").inert = !open;
}
$("#guideBtn").onclick = () => {
  const open = !document.body.classList.contains("guide-open");
  setGuide(open);
  if (desktopGuide.matches && state.route !== "watch") local.set("desktopGuide", open);
};
$("#scrim").onclick = () => setGuide(false);
for (const button of $$("#guide .g-head button")) button.onclick = () => { setGuide(false); $("#guideBtn").focus(); };
function restoreGuide() {
  setGuide(desktopGuide.matches && state.route !== "watch" && local.get("desktopGuide", false), false);
}
desktopGuide.addEventListener("change", restoreGuide);
addEventListener("routechange", (e) => {
  if (desktopGuide.matches && (state.route === "watch" || e.detail === "watch")) restoreGuide();
});
restoreGuide();
addEventListener("click", (e) => {
  if (!desktopGuide.matches && e.target.closest("#guide a[data-nav]")) setGuide(false);
});

// ---------------------------------------------------------------- notifications (new videos from subscriptions)
async function bell() {
  if (settings.hideNotifications) return [];
  try {
    const f = await lib("feed", { ttl: 120000, quiet: true });
    const seen = local.get("bellSeen", 0);
    const fresh = f.items.filter((x) => x.published > seen && !x.short);
    const b = $("#bell .badge");
    b.textContent = fresh.length > 9 ? "9+" : fresh.length;
    b.hidden = !fresh.length;
    return f.items.filter((x) => !x.short).slice(0, 25);
  } catch { return []; }
}
$("#bell").onclick = async (e) => {
  const anchor = e.currentTarget;
  const items = await bell();
  const seen = local.get("bellSeen", 0);
  local.set("bellSeen", Math.floor(Date.now() / 1000));
  $("#bell .badge").hidden = true;
  popup(anchor, `<div class="notif"><div class="nt-h"><b>${$t("알림")}</b><a href="/settings" data-nav>${icon("gear")}</a></div>` +
    (items.length ? items.map((x) => `<a class="nt ${x.published > seen ? "new" : ""}" href="/watch?v=${esc(x.id)}" data-nav>
      <span class="nt-av"><img src="${esc(state.lib.subs[x.authorId]?.thumb || "")}" alt=""></span>
      <span class="nt-tx"><span>${$t("{0}에서 업로드한 동영상: {1}", esc(x.author), esc(x.title))}</span><em>${ago(x.published)}</em></span>
      <img class="nt-th" src="${thumb(x.id, "mqdefault")}" alt=""></a>`).join("") : `<div class="sub" style="padding:24px">${$t("새 소식이 없어요")}</div>`) + "</div>",
    () => { });
};
setInterval(bell, 10 * 60000);

// ---------------------------------------------------------------- account menu
$("#acct").onclick = () => {
  const row = (id, glyph, label) => `<button class="mi" data-a="${id}">${icon(glyph)}<span>${label}</span></button>`;
  const profile = state.lib.profile;
  const sign = GUEST ? row("login", "account", $t("로그인")) : "";
  const edit = PUBLIC || GUEST ? "" : row("profile", "account", "Edit profile");
  const { box, close } = dialog(`<div class="dh"><b>Profile</b><button aria-label="Close" data-close>${icon("close")}</button></div>
    <div class="acct-h">${icon("account")}<div><b>${esc(profile?.name || "You")}</b><span>${$t("내 라이브러리")}</span></div></div>
    <div class="profile-actions">${sign}${edit}
      ${row("you", "libr", $t("내 페이지"))}${row("history", "history", $t("시청 기록"))}${row("subs", "subs", $t("구독 관리"))}
      ${row("lang", "globe", langLabel())}${row("keys", "keyboard", $t("단축키"))}${row("settings", "gear", $t("설정"))}
    </div>`, { cls: "profile-dialog" });
  const actions = {
    login: toGate, you: () => navigate("/feed/you"), profile: editProfile, history: () => navigate("/feed/history"),
    subs: () => navigate("/feed/channels"), settings: () => navigate("/settings"), keys: keysDialog, lang: () => langPicker(false),
  };
  box.querySelector("button")?.focus();
  box.querySelector(".profile-actions").onclick = (event) => {
    const action = actions[event.target.closest("[data-a]")?.dataset.a];
    if (action) { close(); action(); }
  };
};

function editProfile() {
  const profile = state.lib.profile;
  const { box, close } = dialog(`<div class="dh"><b>Edit profile</b><button aria-label="Close" data-close>${icon("close")}</button></div>
    <form class="edit-profile">
      <label>Name<input name="name" required maxlength="40" value="${esc(profile?.name || "")}"></label>
      <button class="pill blue">Save</button>
    </form>`, { cls: "narrow" });
  const form = $("form", box);
  form.elements.name.focus();
  form.onsubmit = async (e) => {
    e.preventDefault();
    const name = form.elements.name.value.trim();
    if (!name) return;
    const save = $("button", form);
    save.disabled = true;
    try {
      const result = await lib("profile", { method: "POST", body: { name, avatar: profile?.avatar || "" } });
      state.lib.profile = result.profile;
      paintProfile();
      if (location.pathname === "/feed/you") render();
      close();
    } catch (error) {
      toast(error.message);
      save.disabled = false;
    }
  };
}

// ---------------------------------------------------------------- language
// asked once on the first visit (the browser's language is preselected), and from the account menu
function langPicker(first) {
  const { box, close } = dialog(`<div class="dh"><b>${icon("globe")} ${langLabel()}</b>${first ? "" : `<button data-close>${icon("close")}</button>`}</div>
    <div class="langs">${LANGS.map(([c, n]) => `<button class="lang ${c === LANG ? "on" : ""}" data-l="${c}">${n}</button>`).join("")}</div>`, { cls: "narrow" });
  box.querySelectorAll("[data-l]").forEach((b) => (b.onclick = () => {
    settings.lang = b.dataset.l;
    if (b.dataset.l === LANG) close(); else location.reload();
  }));
  setTimeout(() => box.querySelector(".lang.on")?.focus(), 50);
}

// ---------------------------------------------------------------- global shortcuts
addEventListener("keydown", (e) => {
  if (e.target.closest("input,textarea,select,[contenteditable]")) return;
  if (e.key === "/" ) { e.preventDefault(); q.focus(); return; }
  if (e.key === "?") { keysDialog(); return; }
  if (!player.info || $("#modal").className === "show") return;
  if (state.route === "watch" || player.mode === "mini" || state.route === "shorts") {
    if (state.route === "shorts" && (e.key === "ArrowUp" || e.key === "ArrowDown")) return;
    if (player.key(e)) e.preventDefault();
  }
});

// ---------------------------------------------------------------- start
// start-up steps: if one fails the page still comes up, and the failure is logged on the server
function step(name, fn) {
  window.__step = name;
  try { fn(); } catch (e) { console.error(name, e); window.__beacon?.({ ev: "initfail", step: name, msg: e && (e.stack || e.message || e) }); }
}
step("mini", initMini);
step("hover", initCardHover);
step("tv", initTV);
step("dearrow", initDeArrow);
step("avatars", initAvatars);
// pictures fade in once loaded (app.css: Motion): mark each picture when it is there, or when it failed
step("imgfx", () => {
  const done = (e) => { if (e.target instanceof HTMLImageElement) e.target.classList.add("ld"); };
  document.addEventListener("load", done, true);
  document.addEventListener("error", done, true);
  document.querySelectorAll("img").forEach((i) => { if (i.complete) i.classList.add("ld"); });
  document.documentElement.classList.add("imgfx");
});
step("cast", () => modeReady.then((pub) => { if (!pub) startReceiver(); }));   // no send-to-TV on public instances
addEventListener("settings", (e) => { if (e.detail === "castReceive") startReceiver(); });
function paintProfile() {
  const profile = state.lib.profile;
  const label = profile?.name || "You";
  const avatar = profile?.avatar || "";
  const button = $("#acct");
  button.setAttribute("aria-label", label);
  const span = button.querySelector("span");
  if (!span || span.dataset.profile === JSON.stringify(profile || null)) return;
  span.dataset.profile = JSON.stringify(profile || null);
  span.textContent = profile ? [...label][0]?.toUpperCase() : "You";
  if (/^data:image\/jpeg;base64,[A-Za-z0-9+/=]+$/.test(avatar)) {
    const img = document.createElement("img");
    img.src = avatar;
    img.alt = "";
    span.replaceChildren(img);
  }
}
let syncingLibrary = false, pendingPageRefresh = "";
async function refreshLibrary() {
  if (syncingLibrary || document.hidden) return;
  syncingLibrary = true;
  try {
    const before = state.lib;
    const after = await loadLib({ strict: true });
    dispatchEvent(new CustomEvent("hikari:sync-status", { detail: new Date() }));
    paintProfile();
    const historyChanged = before.historyRevision && before.historyRevision !== after.historyRevision;
    const subscriptionsChanged = JSON.stringify(before.subs) !== JSON.stringify(after.subs);
    const listsChanged = ["wl", "likes", "playlists"].some((key) => JSON.stringify(before[key]) !== JSON.stringify(after[key]));
    if (historyChanged) { dropCache("/yt/hist"); dropCache("/yt/pos"); }
    if (subscriptionsChanged) dropCache("/yt/feed");
    const route = state.route;
    if ((historyChanged && ["history", "you"].includes(route)) ||
        (subscriptionsChanged && ["subs", "channels"].includes(route)) ||
        (listsChanged && ["you", "playlist", "playlists"].includes(route))) pendingPageRefresh = location.href;
    if (pendingPageRefresh === location.href && !document.activeElement?.matches("input, select, textarea") &&
        !$("#popup").classList.contains("show") && !$("#modal").classList.contains("show")) {
      pendingPageRefresh = "";
      saveScroll();
      markRestore();
      await render();
    }
  } catch { dispatchEvent(new CustomEvent("hikari:sync-status", { detail: null })); }
  finally { syncingLibrary = false; }
}
refreshLibrary().then(() => bell());
setInterval(refreshLibrary, 5000);
addEventListener("hikari:sync", refreshLibrary);
addEventListener("focus", refreshLibrary);
document.addEventListener("visibilitychange", refreshLibrary);
if (!history.state) history.replaceState({ k: "first" }, "");
window.__step = "render";
render().then(() => (window.__step = "rendered")).catch((e) => window.__beacon?.({ ev: "renderfail", msg: e && (e.stack || e.message) }));
if ("serviceWorker" in navigator) navigator.serviceWorker.getRegistrations().then((rs) => rs.forEach((r) => { if (r.scope === location.origin + "/") r.unregister(); })).catch(() => { });
