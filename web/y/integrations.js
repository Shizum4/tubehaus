import { $, esc, icon, lib, modeReady, settings, toast } from "./util.js";
import { dialog, player, state } from "./core.js";

const tabs = {
  home: ["/", "Home", "home"], subs: ["/feed/subscriptions", "Subscriptions", "subs"],
  music: ["/feed/music", "Music", "music"], you: ["/feed/library", "Library", "libr"],
  live: ["/feed/live", "Live", "live"], reels: ["/feed/reels", "Shorts", "shorts"],
  community: ["/feed/community", "Community", "chat"],
};
const optional = { subs: "hideSubscriptions", music: "hideMusic" };
const features = { live: "twitchEnabled", reels: "instagramEnabled", community: "communityEnabled" };
const order = () => [...new Set([...(Array.isArray(settings.tabOrder) ? settings.tabOrder : []), ...Object.keys(tabs)])]
  .filter((id) => Object.hasOwn(tabs, id));
const enabled = (id) => optional[id] ? !settings[optional[id]] : features[id] ? !!settings[features[id]] : true;

export function updateTabs(publicMode) {
  for (const nav of document.querySelectorAll("#guide .g-sec, #mguide, #bnav")) {
    if (nav.id !== "mguide" && nav.id !== "bnav" && !nav.querySelector('[data-r="home"]')) continue;
    for (const id of Object.keys(tabs)) nav.querySelector(`[data-r="${id}"]`)?.remove();
    for (const id of order().filter((key) => enabled(key) && (!publicMode || !features[key]))) {
      const [href, name, ic] = tabs[id];
      const a = document.createElement("a");
      a.className = "gi" + (state.route === id ? " act" : "");
      a.href = href;
      a.setAttribute("data-nav", "");
      a.dataset.r = id;
      a.innerHTML = `${icon(ic)}<span>${name}</span>`;
      nav.append(a);
    }
  }
}

export function editTabs(box, publicMode) {
  const draw = () => {
    const ids = order().filter((id) => !publicMode || !features[id]);
    box.innerHTML = ids.map((id, i) => {
      const name = tabs[id][1];
      return `<div class="sx-row">
        <span class="sx-tx"><b>${name}</b>${optional[id] || features[id] ? "" : "<small>Always shown</small>"}</span>
        ${optional[id] || features[id] ? `<input type="checkbox" aria-label="Show ${name}" data-tab="${id}" ${enabled(id) ? "checked" : ""}>` : ""}
        <button class="pill" data-up="${id}" aria-label="Move ${name} up" ${i ? "" : "disabled"}>↑</button>
        <button class="pill" data-down="${id}" aria-label="Move ${name} down" ${i === ids.length - 1 ? "disabled" : ""}>↓</button>
      </div>`;
    }).join("");
  };
  box.onchange = (e) => {
    const id = e.target.dataset.tab;
    if (optional[id]) settings[optional[id]] = !e.target.checked;
    else if (features[id]) settings[features[id]] = e.target.checked;
  };
  box.onclick = (e) => {
    const id = e.target.dataset.up || e.target.dataset.down;
    if (!id) return;
    const ids = order().filter((key) => !publicMode || !features[key]);
    const i = ids.indexOf(id), j = i + (e.target.dataset.up ? -1 : 1);
    if (j < 0 || j >= ids.length) return;
    [ids[i], ids[j]] = [ids[j], ids[i]];
    settings.tabOrder = ids;
    draw();
    box.querySelector(`[data-${e.target.dataset.up ? "up" : "down"}="${id}"]:not(:disabled)`)?.focus();
  };
  draw();
}

async function providerPage(page, id) {
  if (await modeReady || !enabled(id)) {
    page.textContent = "Enable this tab in Settings → Navigation.";
    return false;
  }
  return page.isConnected;
}
const channelId = (v) => /^[a-z0-9_]{2,25}$/.test(v || "") ? v : "";
const twitchUrl = (id) => `https://www.twitch.tv/${id}`;
const external = (url, name) => `<a class="pill" href="${esc(url)}" target="_blank" rel="noopener noreferrer">${name}</a>`;

export async function savedTwitchLinks(box) {
  box.innerHTML = '<p><a class="pill" href="/feed/live" data-nav>Saved Twitch streamers</a></p>';
  try {
    const { saved } = await lib("twitch?saved=1");
    if (box.isConnected && saved.length) {
      box.insertAdjacentHTML("beforeend", '<p class="provider-form">' +
        saved.filter(channelId).map((id) => external(twitchUrl(id), esc(id))).join("") + '</p>');
    }
  } catch { /* The Live page has its own connection status. */ }
}

function twitchFrame(channel, chat = false) {
  const url = new URL(chat ? `https://www.twitch.tv/embed/${channel}/chat` : "https://player.twitch.tv/");
  if (!chat) {
    url.searchParams.set("channel", channel);
    url.searchParams.set("autoplay", "false");
  }
  url.searchParams.set("parent", location.hostname);
  const { box } = dialog(`<div class="dh"><b>${esc(channel)}</b><button data-close aria-label="Close">×</button></div>
    <iframe title="${chat ? "Twitch chat" : "Twitch player"}" src="${esc(url.href)}" class="provider-frame" referrerpolicy="strict-origin-when-cross-origin" allowfullscreen></iframe>
    <p>${external(chat ? `https://www.twitch.tv/popout/${channel}/chat` : twitchUrl(channel), "Open in Twitch")}</p>`);
  return box;
}

export async function livePage(page, _match, alive) {
  if (!await providerPage(page, "live") || !alive()) return;
  page.innerHTML = `<section class="provider-page"><h1>Live</h1>
    <form class="provider-form"><label for="twitch-q">Twitch search</label>
    <input id="twitch-q" maxlength="80" placeholder="Channel or category"><button class="pill">Search</button>
    <button class="pill" type="button" data-save>Save channel</button></form>
    <p role="status"></p><div data-rows></div></section>`;
  const q = $("#twitch-q", page), status = $("[role=status]", page), rows = $("[data-rows]", page);
  let version = 0;
  const draw = async (query = "", game = "") => {
    const request = ++version;
    status.textContent = "Loading Twitch channels…";
    try {
      const data = await lib("twitch?" + new URLSearchParams({ q: query, game }));
      if (!alive() || request !== version) return;
      status.textContent = data.error || (data.configured ? "" : "Twitch discovery requires a client ID and secret on the Hikari PC. You can still save channels by name.");
      const saved = new Set(data.saved);
      const channels = new Map(data.channels.map((item) => [item.login, item]));
      const render = (item) => `<article class="provider-row">
        ${item.live ? `<button class="provider-twitch-cover" data-play="${esc(item.login)}" aria-label="Watch ${esc(item.name)}">
        <img src="${esc(item.thumbnail)}" alt="" loading="lazy"></button>` : ""}
        <div><b>${esc(item.name)}</b>
        <small>${[item.game, item.title, item.live && `${item.viewers.toLocaleString()} watching`].filter(Boolean).map(esc).join(" · ")}</small></div>
        ${item.live ? `<button class="pill" data-play="${esc(item.login)}">Watch</button>` : ""}
        <button class="pill" data-channel="${esc(item.login)}">${saved.has(item.login) ? "Remove" : "Save"}</button></article>`;
      const savedRows = [...saved].map((id) => channels.get(id) || {login: id, name: id});
      const browseRows = data.channels.filter((item) => !saved.has(item.login));
      const categories = data.categories.map((c) => `<button class="pill" data-game="${esc(c.id)}">${esc(c.name)}</button>`).join(" ");
      rows.innerHTML = `${game ? '<button class="pill" data-all>All categories</button>' : ""}
        ${categories ? `<h2>Categories</h2><div class="provider-form">${categories}</div>` : ""}
        <h2>Saved streamers</h2>${savedRows.map(render).join("") || "<p>No saved streamers yet.</p>"}
        <h2>${query ? "Search results" : "Discover"}</h2>${browseRows.map(render).join("") || "<p>No channels to show.</p>"}`;
      rows.onclick = async (e) => {
        if (e.target.closest("[data-all]")) return draw();
        const category = e.target.closest("[data-game]")?.dataset.game;
        if (category) return draw("", category);
        const playing = channelId(e.target.closest("[data-play]")?.dataset.play);
        if (playing) return twitchFrame(playing);
        const id = channelId(e.target.dataset.channel);
        if (id) await save(id, !saved.has(id), query, game);
      };
    } catch (e) {
      if (alive() && request === version) status.textContent = e.message;
    }
  };
  async function save(channel, on, query, game) {
    if (!channel) return toast("Enter a Twitch channel name.");
    try { await lib("twitch", { method: "POST", body: { channel, save: on } }); await draw(query, game); }
    catch (e) { toast(e.message); }
  }
  $("form", page).onsubmit = (e) => { e.preventDefault(); draw(q.value.trim()); };
  $("[data-save]", page).onclick = () => save(channelId(q.value.trim().toLowerCase()), true, "");
  await draw();
}

function playReels(items, start) {
  const { box } = dialog(`<div class="dh"><b>Instagram Reels</b><button data-close aria-label="Close">×</button></div>
    <div class="reel-player"><video controls playsinline loop></video><p role="status"></p>
    <div class="provider-form"><button class="pill" data-prev>Previous</button><span data-index></span>
    <button class="pill" data-next>Next</button><a class="pill" target="_blank" rel="noopener noreferrer">Instagram</a></div></div>`);
  let index = start, request = 0, touchY;
  const video = $("video", box), status = $("[role=status]", box);
  async function show(next) {
    index = Math.max(0, Math.min(items.length - 1, next));
    const reel = items[index], version = ++request;
    video.pause();
    video.removeAttribute("src");
    video.load();
    $("a", box).href = reel.url;
    $("[data-index]", box).textContent = `${index + 1} of ${items.length}`;
    $("[data-prev]", box).disabled = index === 0;
    $("[data-next]", box).disabled = index === items.length - 1;
    status.textContent = "Loading reel…";
    try {
      const url = reel.media || (await lib("instagram/reel?id=" + encodeURIComponent(reel.id))).url;
      if (!box.isConnected || version !== request) return;
      status.textContent = reel.title;
      video.src = url;
      video.play().catch(() => {});
    } catch (e) {
      if (box.isConnected && version === request) status.textContent = e.message;
    }
  }
  video.addEventListener("play", () => player.video.pause());
  video.onerror = () => { if (video.hasAttribute("src")) status.textContent = "Unable to play this reel. Open it in Instagram."; };
  $("[data-prev]", box).onclick = () => show(index - 1);
  $("[data-next]", box).onclick = () => show(index + 1);
  box.addEventListener("touchstart", (e) => { touchY = e.touches[0].clientY; }, { passive: true });
  box.addEventListener("touchend", (e) => {
    const delta = e.changedTouches[0].clientY - touchY;
    const next = index + (delta < 0 ? 1 : -1);
    if (Math.abs(delta) > 65 && next >= 0 && next < items.length) show(next);
  }, { passive: true });
  show(start);
}

export async function reelsPage(page, _match, alive) {
  if (!await providerPage(page, "reels") || !alive()) return;
  page.innerHTML = `<section class="provider-page"><h1>Shorts</h1>
    <form class="provider-form" data-instagram-search><label for="insta-topic">Instagram hashtag</label>
      <input id="insta-topic" maxlength="60" placeholder="#nature"><button class="pill">Search</button>
    </form>
    <p data-discovery-status role="status"></p><div data-discovery></div>
    <h2>Instagram library</h2>
    <form class="provider-form" data-reel-form><label for="reel-url">Instagram reel link</label>
    <input type="url" id="reel-url" maxlength="300" placeholder="https://www.instagram.com/reel/…"><button class="pill">Save reel</button></form>
    <label class="pill provider-upload">Import Instagram JSON<input type="file" accept=".json" multiple></label>
    <p role="status"></p><div data-rows></div></section>`;
  const status = $("[role=status]:not([data-discovery-status])", page), rows = $("[data-rows]", page);
  const discovery = $("[data-discovery]", page), discoveryStatus = $("[data-discovery-status]", page);
  let discoveryVersion = 0;
  async function discover(query) {
    const version = ++discoveryVersion;
    discoveryStatus.textContent = "Loading Instagram…";
    try {
      const data = await lib("instagram/discover?q=" + encodeURIComponent(query));
      if (!alive() || version !== discoveryVersion) return;
      discoveryStatus.textContent = data.error || (!data.configured ? "Configure Meta discovery on the Hikari PC to browse Instagram." :
        data.items.length ? "" : "No videos found for this hashtag.");
      discovery.innerHTML = data.items.map((reel, i) => `<article class="provider-row"><div><b>${esc(reel.title)}</b></div>
        <button class="pill" data-open-reel="${i}">Play</button></article>`).join("");
      discovery.onclick = (e) => {
        if (e.target.dataset.openReel != null) playReels(data.items, Number(e.target.dataset.openReel));
      };
    } catch (error) { if (alive() && version === discoveryVersion) discoveryStatus.textContent = error.message; }
  }
  $("[data-instagram-search]", page).onsubmit = (e) => { e.preventDefault(); discover($("#insta-topic", page).value.trim()); };
  discover("");
  let items = [];
  async function draw() {
    try { items = (await lib("instagram")).items; }
    catch (e) { status.textContent = e.message; return; }
    if (!alive()) return;
    const groups = [...new Set(items.flatMap((item) => item.groups))].sort();
    rows.innerHTML = groups.map((group) => `<h2>${esc(group)}</h2>${items.filter((item) => item.groups.includes(group)).map((item) =>
      `<article class="provider-row"><div><b>${esc(item.title)}</b></div>
      ${item.url.includes("/reel/") ? `<button class="pill" data-reel="${esc(item.id)}">Play</button>` : ""}
      ${external(item.url, "Open in Instagram")}<button class="pill" data-remove="${esc(item.id)}">Remove</button></article>`).join("")}`).join("") || "<p>Your Instagram library is empty.</p>";
  }
  $("[data-reel-form]", page).onsubmit = async (e) => {
    e.preventDefault();
    const input = $("#reel-url", page);
    try {
      await lib("instagram", { method: "POST", body: { action: "save", url: input.value } });
      input.value = "";
      await draw();
    } catch (error) { status.textContent = error.message; }
  };
  $('input[type=file]', page).onchange = async (e) => {
    const errors = [];
    for (const file of e.target.files) {
      try {
        if (file.size > 8_000_000) throw new Error("Choose an Instagram JSON file under 8 MB.");
        await lib("instagram", { method: "POST", body: { action: "import", name: file.name, text: await file.text() } });
      } catch (error) { errors.push(error.message); }
    }
    e.target.value = "";
    await draw();
    status.textContent = errors.join(" ") || `${items.length} posts in your Instagram library.`;
  };
  rows.onclick = async (e) => {
    if (e.target.dataset.reel) {
      const reels = items.filter((item) => item.url.includes("/reel/"));
      return playReels(reels, reels.findIndex((item) => item.id === e.target.dataset.reel));
    }
    if (!e.target.dataset.remove) return;
    try {
      await lib("instagram", { method: "POST", body: { action: "remove", id: e.target.dataset.remove } });
      await draw();
    } catch (error) { status.textContent = error.message; }
  };
  await draw();
}

export async function communityPage(page, _match, alive) {
  if (!await providerPage(page, "community") || !alive()) return;
  page.innerHTML = `<section class="provider-page"><h1>Community</h1>
    ${settings.instagramEnabled ? external("https://www.instagram.com/direct/inbox/", "Instagram Direct") : ""}
    ${settings.twitchEnabled ? "<h2>Twitch chat</h2><div data-rows></div>" : ""}
    ${!settings.instagramEnabled && !settings.twitchEnabled ? "<p>Enable Live or Shorts in Settings → Navigation.</p>" : ""}</section>`;
  const rows = $("[data-rows]", page);
  if (!rows) return;
  try {
    const d = await lib("twitch?saved=1");
    if (!alive()) return;
    rows.innerHTML = d.saved.map((id) => `<button class="pill" data-chat="${esc(id)}">${esc(id)}</button>`).join(" ") || "Save a Twitch channel in Live to open its chat here.";
    rows.onclick = (e) => { const id = channelId(e.target.dataset.chat); if (id) twitchFrame(id, true); };
  } catch (e) { rows.textContent = e.message; }
}
