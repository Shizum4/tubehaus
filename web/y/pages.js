import { $, $$, el, esc, icon, api, lib, settings, local, toast, fmtTime, fmtViews, ago, thumb, normVideo, pickThumb, localUrl, safeHtml, linkify, dropCache, PUBLIC, GUEST, localLibrary, IPHONE, IPAD, siteName, KEEP, kept, modeReady, SERVER_SETTINGS, ACCENTS, copy } from "./util.js";
import { state, card, metaLine, chAvatar, channelCard, playlistCard, norm, remember, known, fillProgress, infinite, avatar, subBtn, isSub, navigate, popup, mi, videoMenu, dialog, loadLib, setList, pageCleanup, renderGuideSubs } from "./core.js";
import { SB_CATS } from "./player.js";
import { $t, LANG, LANGS, LOCALE, REGION, fmtShort, langLabel } from "./i18n.js";
import { bgFallback } from "./avatars.js";
import { LOCAL_SORTS, viewLimit, refineSearch, searchSourceSort } from "./search-filters.js";

import { editTabs, savedTwitchLinks } from "./integrations.js";

const grid = (cls = "") => `<div class="vgrid ${cls}"></div>`;
const spinner = `<div class="loading"><div class="spinner"></div></div>`;
const skel = (n = 12) => `<div class="sk"><i class="skt"></i><i class="skl"></i><i class="skl s"></i></div>`.repeat(n);
const skelRows = (n = 6) => `<div class="sk row"><i class="skt"></i><div><i class="skl"></i><i class="skl s"></i><i class="skl s"></i></div></div>`.repeat(n);
const empty = (ic, msg, extra = "") => `<div class="empty">${icon(ic)}<p>${msg}</p>${extra}</div>`;

function append(box, list, kind, extra) {
  box.insertAdjacentHTML("beforeend", list.map((v) => card(v, kind, extra)).join(""));
  fillProgress(box);
}

const feedNorm = (items) => remember(items.map((x) => normVideo({ ...x, authorThumb: state.lib.subs[x.authorId]?.thumb })));

const CHIPS = [
  ["all", $t("전체")], ["live", $t("실시간")], ["music", $t("음악")], ["news", $t("뉴스")], ["game", $t("게임")],
  ["sports", $t("스포츠")], ["learn", $t("학습")], ["fashion", $t("패션·뷰티")], ["movie", $t("영화")], ["cook", $t("요리")],
  ["recent", $t("최근에 업로드된 동영상")], ["watched", $t("감상한 동영상")],
];
const CHIP_TOPIC = { live: "live", music: "music", news: "news", game: "gaming", sports: "sports", learn: "learning", fashion: "fashion" };
const CHIP_SEARCH = {
  live: { q: $t("라이브"), features: "live", sort: "relevance" },
  music: { q: $t("음악"), date: "week", sort: "views" },
  news: { q: $t("뉴스"), date: "today", sort: "views" },
  sports: { q: $t("스포츠 하이라이트"), date: "week", sort: "views" },
  movie: { q: $t("영화 리뷰"), date: "month", sort: "views" },
  cook: { q: $t("요리 레시피"), date: "month", sort: "views" },
  learn: { q: $t("강의"), date: "month", sort: "views" },
  fashion: { q: $t("패션·뷰티"), date: "week", sort: "views" },
};

export async function home(page, m, alive) {
  const chip = settings.calm ? "recent" : new URLSearchParams(location.search).get("chip") || "all";
  page.innerHTML = `<div class="chips">${CHIPS.map(([k, l]) => `<a class="chip ${k === chip ? "on" : ""}" href="/?chip=${k}" data-nav>${l}</a>`).join("")}</div>
    <div data-ctx="home">${grid("home")}</div>`;
  const box = $(".vgrid", page);
  box.innerHTML = skel();
  await state.libReady;
  if (chip === "all" && settings.resume) void continueWatching(box.parentElement, alive);
  let pool = [];
  let more = null;
  if (CHIP_TOPIC[chip] && await topicShelves(box, CHIP_TOPIC[chip], alive)) return;
  if (chip === "all") {
    pool = await homeMix();
  } else if (chip === "recent") {
    const f = await lib("feed", { ttl: 60000 });
    pool = feedNorm(f.items.filter((x) => !x.short));
  } else if (chip === "watched") {
    const h = await lib("hist?n=200", { ttl: 30000 });
    pool = remember(h.items.map(normVideo));
  } else if (chip === "game") {
    pool = norm(await api(`/api/v1/trending?region=${REGION}&type=gaming`, { ttl: 600000 }));
  } else {
    const p = CHIP_SEARCH[chip];
    let pg = 1;
    const q = (n) => `/api/v1/search?${new URLSearchParams({ q: p.q, type: "video", region: REGION, page: n, sort: p.sort, ...(p.date ? { date: p.date } : {}), ...(p.features ? { features: p.features } : {}) })}`;
    pool = norm(await api(q(1), { ttl: 300000 }));
    more = async () => { const r = norm(await api(q(++pg), { ttl: 300000 })); append(box, r, "grid", ""); return r.length > 0; };
  }
  if (!alive()) return;
  box.innerHTML = "";
  if (!pool.length) {
    box.outerHTML = chip === "recent" || chip === "all"
      ? empty("subs", $t("구독한 채널이 없어서 보여줄 영상이 아직 없어요. 검색해서 마음에 드는 채널을 구독해 보세요."), `<a class="pill" href="/feed/channels" data-nav>${$t("구독 가져오기")}</a>`)
      : empty("info", $t("영상이 없어요"));
    return;
  }
  let i = 0;
  const step = () => { const part = pool.slice(i, i + 24); i += 24; append(box, part, "grid", ""); return i < pool.length; };
  step();
  infinite(box, async () => (i < pool.length ? step() : more ? more() : false));
}

async function continueWatching(feed, alive) {
  try {
    const { items } = await lib("hist?n=40", { ttl: 15000, quiet: true });
    const ids = [...new Set(items.map((video) => video.id))];
    if (!ids.length || !alive()) return;
    const positions = await lib("pos?ids=" + ids.join(","), { quiet: true });
    if (!alive()) return;
    const shelf = remember(items.map(normVideo)).filter((video) => {
      const [time, duration] = positions[video.id] || [];
      return time >= 5 && duration > 0 && time / duration < .93 &&
        !video.live && !video.short && !state.hidden.has(video.id);
    }).slice(0, 12);
    if (!shelf.length) return;
    const section = el(`<section class="continue-shelf" aria-label="${esc($t("이어서 보기"))}">
      <div class="shelf-h"><b>${$t("이어서 보기")}</b></div>
      <div class="hrow">${shelf.map((video) => card(video, "grid", `&t=${Math.floor(positions[video.id][0])}s`)).join("")}</div>
    </section>`);
    feed.before(section);
    fillProgress(section);
  } catch {
  }
}

export async function topicShelves(box, key, alive) {
  let d;
  try { d = await lib(`topic?key=${key}&region=${REGION}&hl=${LANG}`, { ttl: 900000, quiet: true }); } catch { return false; }
  if (!alive()) return true;
  const shelves = (d.shelves || []).map((s) => {
    const items = s.items || [];
    const vids = norm(items.filter((x) => x.type === "video"));
    const byId = new Map(vids.map((v) => [v.id, v]));
    return { title: s.title, list: items.map((x) => (x.type === "playlist" ? { pl: x } : byId.get(x.videoId))).filter(Boolean) };
  }).filter((s) => s.list.length);
  if (!shelves.length) return false;
  const SHOW = 8;
  const cardOf = (x) => (x.pl ? playlistCard(x.pl) : card(x, x.short ? "short" : "grid"));
  const wrap = el(`<div class="topic"></div>`);
  wrap.innerHTML = shelves.map((s, i) => {
    const shorts = s.list.every((x) => x.short);
    const body = shorts
      ? `<div class="shorts-row">${s.list.map(cardOf).join("")}</div>`
      : `<div class="vgrid">${s.list.map((x, k) => (k < SHOW ? cardOf(x) : cardOf(x).replace(/^<div class="card/, '<div hidden class="card'))).join("")}</div>`
        + (s.list.length > SHOW ? `<button class="pill ghost topic-more">${$t("{0}개 더보기", s.list.length - SHOW)}</button>` : "");
    return `<section class="topic-shelf">${s.title ? `<div class="shelf-h"><b>${esc(s.title)}</b></div>` : ""}${body}</section>`;
  }).join("");
  wrap.addEventListener("click", (e) => {
    const b = e.target.closest(".topic-more");
    if (!b) return;
    const sec = b.closest(".topic-shelf");
    const open = !sec.classList.toggle("open");
    const cards = $$(".vgrid > .card", sec);
    cards.forEach((c, k) => { if (k >= SHOW) c.hidden = open; });
    b.textContent = open ? $t("{0}개 더보기", cards.length - SHOW) : $t("간략히 보기");
  });
  box.replaceWith(wrap);
  fillProgress(wrap);
  return true;
}

async function homeMix() {
  const [feed, hist, trend] = await Promise.allSettled([
    lib("feed", { ttl: 120000 }),
    lib("hist?n=6", { ttl: 30000 }),
    api(`/api/v1/trending?region=${REGION}&type=gaming`, { ttl: 600000 }),
  ]);
  const watched = new Set();
  const histItems = hist.status === "fulfilled" ? hist.value.items : [];
  histItems.forEach((h) => watched.add(h.id));
  const rel = (await Promise.allSettled(histItems.slice(0, 3).map((h) => api(`/api/v1/videos/${h.id}`, { ttl: 1800000 }))))
    .filter((r) => r.status === "fulfilled").map((r) => norm(r.value.recommendedVideos || []));
  const feedItems = feed.status === "fulfilled" ? feedNorm(feed.value.items.filter((x) => !x.short)) : [];
  const pools = [
    feedItems.filter((v) => Date.now() / 1000 - v.published < 7 * 86400),
    ...rel,
    trend.status === "fulfilled" ? norm(trend.value) : [],
    feedItems.filter((v) => Date.now() / 1000 - v.published >= 7 * 86400),
  ].map((p) => p.filter((v) => !watched.has(v.id)));
  const out = [], seen = new Set();
  let added = true;
  while (added) {
    added = false;
    for (const p of pools) {
      for (let k = 0; k < (p === pools[0] ? 2 : 1); k++) {
        const v = p.shift();
        if (!v) break;
        added = true;
        if (!seen.has(v.id)) { seen.add(v.id); out.push(v); }
      }
    }
  }
  if (!out.length) {
    const starters = ["science explained", "video game analysis", "live music performance"];
    const results = await Promise.allSettled(starters.map((q) => api(
      "/api/v1/search?" + new URLSearchParams({ q, type: "video", region: REGION }),
      { ttl: 600000, quiet: true },
    )));
    for (const result of results) {
      if (result.status !== "fulfilled") continue;
      for (const video of norm(result.value).slice(0, 8)) {
        if (watched.has(video.id) || seen.has(video.id)) continue;
        seen.add(video.id);
        out.push(video);
      }
    }
  }
  return out;
}

const FILTERS = {
  date: [$t("업로드 날짜"), [["", $t("전체")], ["hour", $t("지난 1시간")], ["today", $t("오늘")], ["week", $t("이번 주")], ["month", $t("이번 달")], ["year", $t("올해")]]],
  type: [$t("구분"), [["all", $t("전체")], ["video", $t("동영상")], ["channel", $t("채널")], ["playlist", $t("재생목록")], ["movie", $t("영화")]]],
  duration: [$t("길이"), [["", $t("전체")], ["short", $t("4분 미만")], ["medium", $t("4~20분")], ["long", $t("20분 초과")]]],
  features: [$t("기능별"), [["live", $t("실시간")], ["4k", "4K"], ["hd", "HD"], ["subtitles", $t("자막")], ["creative_commons", $t("크리에이티브 커먼즈")], ["360", "360°"], ["vr180", "VR180"], ["3d", "3D"], ["hdr", "HDR"], ["location", $t("위치")], ["purchased", $t("구매함")]]],
  sort: [$t("정렬기준"), [["relevance", $t("관련성")], ["date", $t("업로드 날짜")], ["views", $t("조회수")], ["views_asc", $t("조회수 낮은순")], ["date_asc", $t("오래된 업로드순")], ["rating", $t("평점")]]],
};
export async function search(page, m, alive) {
  const sp = new URLSearchParams(location.search);
  const q = sp.get("search_query") || sp.get("q") || "";
  $("#q").value = q;
  if (q) document.title = q + " - " + siteName();
  if (!q) { page.innerHTML = empty("search", $t("검색어를 입력하세요")); return; }
  const f = { date: sp.get("date") || "", type: sp.get("type") || "all", duration: sp.get("duration") || "", features: (sp.get("features") || "").split(",").filter(Boolean), sort: sp.get("sort") || "relevance", min_views: viewLimit(sp.get("min_views")), max_views: viewLimit(sp.get("max_views")) };
  if (!FILTERS.sort[1].some(([v]) => v === f.sort)) f.sort = "relevance";
  const ranged = f.min_views !== "" || f.max_views !== "";
  const localMode = ranged || LOCAL_SORTS.has(f.sort);
  if (localMode) f.type = "video";
  const query = (nf) => {
    const u = new URLSearchParams({ search_query: q });
    for (const [k, v] of Object.entries(nf)) { const s = Array.isArray(v) ? v.join(",") : v; if (s !== "" && !(k === "type" && s === "all") && !(k === "sort" && s === "relevance")) u.set(k, s); }
    u.set("filters", "1");
    return "/results?" + u;
  };
  const open = sp.get("filters") === "1";
  const active = (f.date ? 1 : 0) + (f.type !== "all" ? 1 : 0) + (f.duration ? 1 : 0) + f.features.length + (f.sort !== "relevance" ? 1 : 0) + (ranged ? 1 : 0);
  page.innerHTML = `<div class="search-page"><div class="sp-top"><button class="pill ghost filt" aria-expanded="${open}">${$t("{0} 필터{1}", icon("tune"), active ? ` (${active})` : "")}</button></div>
    <div class="filters"${open ? "" : " hidden"}></div><p class="search-note" role="status" hidden></p><div class="results"></div><button class="pill search-more" hidden>${$t("결과 더 불러오기")}</button></div>`;
  const filt = $(".filters", page);
  filt.innerHTML = Object.entries(FILTERS).map(([k, [title, opts]]) => `<div class="fcol"><h4>${title}</h4>${opts.map(([v, l]) => {
    const on = k === "features" ? f.features.includes(v) : f[k] === v;
    const nf = { ...f, features: [...f.features] };
    if (k === "features") nf.features = on ? nf.features.filter((x) => x !== v) : [...nf.features, v];
    else nf[k] = on && v && k !== "type" && k !== "sort" ? "" : v;
    if (k === "type" && !["all", "video"].includes(v)) {
      nf.min_views = nf.max_views = "";
      if (LOCAL_SORTS.has(nf.sort)) nf.sort = "relevance";
    }
    if (LOCAL_SORTS.has(nf.sort) || nf.min_views !== "" || nf.max_views !== "") nf.type = "video";
    return `<a href="${esc(query(nf))}" data-nav class="${on ? "on" : ""}">${l}${on && v && k !== "type" && k !== "sort" ? " " + icon("close") : ""}</a>`;
  }).join("")}</div>`).join("") + `<form class="view-range fcol"><h4>${$t("조회수 범위")}</h4>
    <label>${$t("최소 조회수")}<input name="min_views" type="number" min="0" step="1" inputmode="numeric" value="${f.min_views}" placeholder="0"></label>
    <label>${$t("최대 조회수")}<input name="max_views" type="number" min="0" step="1" inputmode="numeric" value="${f.max_views}" placeholder="${esc($t("제한 없음"))}"></label>
    <div class="vr-act"><button class="pill" type="submit">${$t("적용")}</button>${ranged ? `<a class="pill ghost" href="${esc(query({ ...f, min_views: "", max_views: "" }))}" data-nav>${$t("범위 지우기")}</a>` : ""}</div></form>`;
  const rf = $(".view-range", filt), minI = $("[name=min_views]", rf), maxI = $("[name=max_views]", rf);
  const check = () => maxI.setCustomValidity(minI.value !== "" && maxI.value !== "" && +minI.value > +maxI.value ? $t("최대 조회수는 최소 조회수 이상이어야 해요") : "");
  minI.oninput = maxI.oninput = check;
  rf.onsubmit = (e) => {
    e.preventDefault();
    check();
    if (!rf.reportValidity()) return;
    const nf = { ...f, min_views: viewLimit(minI.value), max_views: viewLimit(maxI.value) };
    if (nf.min_views !== "" || nf.max_views !== "") nf.type = "video";
    navigate(query(nf));
  };
  $(".filt", page).onclick = (e) => { filt.hidden = !filt.hidden; e.currentTarget.setAttribute("aria-expanded", String(!filt.hidden)); };
  const box = $(".results", page), note = $(".search-note", page), more = $(".search-more", page);
  box.innerHTML = skelRows();
  let pg = 1;
  const url = (n) => {
    const u = new URLSearchParams({ q, page: n, region: REGION, type: f.type, sort: searchSourceSort(f.sort) });
    if (f.date) u.set("date", f.date);
    if (f.duration) u.set("duration", f.duration);
    if (f.features.length) u.set("features", f.features.join(","));
    return "/api/v1/search?" + u;
  };
  const draw = (list) => {
    const html = list.map((x) => {
      if (x.type === "channel") return channelCard(x);
      if (x.type === "playlist") return `<div class="row-pl">${playlistCard(x)}</div>`;
      if (x.type === "hashtag" || x.type === "shortVideo" || x.short) return "";
      const v = remember([normVideo(x)])[0];
      return card(v, "row");
    }).join("");
    box.insertAdjacentHTML("beforeend", html);
    fillProgress(box);
  };
  const first = await api(url(1), { ttl: 120000 });
  if (!alive()) return;
  box.innerHTML = "";
  if (localMode) {
    const loaded = [], seen = new Set();
    const render = (items) => {
      for (const x of items) if (x.videoId && !seen.has(x.videoId)) { seen.add(x.videoId); loaded.push(x); }
      const done = !items.length;
      const hits = refineSearch(loaded, f);
      box.innerHTML = "";
      if (hits.length) draw(hits);
      else box.innerHTML = empty("search", $t("불러온 결과에 맞는 동영상이 없어요"));
      note.hidden = false;
      note.textContent = $t("불러온 동영상 {0}개 중 {1}개가 맞아요. 이 정렬과 조회수 범위는 불러온 결과 안에서만 적용돼요.", loaded.length, hits.length) + (done ? " " + $t("더 불러올 결과가 없어요") : "");
      more.hidden = done;
    };
    render(first);
    more.onclick = async () => {
      more.disabled = true;
      try {
        const next = await api(url(pg + 1), { ttl: 120000 });
        if (!alive()) return;
        pg++;
        render(next);
      } catch (e) { if (alive()) toast(e.message); }
      finally { more.disabled = false; }
    };
  } else {
    if (!first.length) { box.innerHTML = empty("search", $t("검색결과가 없습니다"), `<p class='sub'>${$t("다른 검색어를 시도하거나 필터를 지워 보세요")}</p>`); return; }
    draw(first);
    infinite(box, async () => { const r = await api(url(++pg), { ttl: 120000 }); if (!alive()) return false; draw(r); return r.length > 0; });
  }
  const h = local.get("sh", []).filter((x) => x !== q);
  h.unshift(q);
  local.set("sh", h.slice(0, 30));
}

const ucidCache = new Map();
async function resolveChannel(path) {
  const m = path.match(/^\/channel\/(UC[\w-]{22})/);
  if (m) return m[1];
  const key = (path.match(/^\/(@[^/]+|c\/[^/]+|user\/[^/]+)/) || [path])[0];
  if (ucidCache.has(key)) return ucidCache.get(key);
  const r = await api(`/api/v1/resolveurl?url=${encodeURIComponent("https://www.youtube.com" + decodeURIComponent(key))}`, { ttl: 86400000 });
  if (!r.ucid) throw new Error($t("채널을 찾을 수 없어요"));
  ucidCache.set(key, r.ucid);
  return r.ucid;
}
const CTABS = [["", $t("홈")], ["videos", $t("동영상")], ["streams", $t("라이브")], ["playlists", $t("재생목록")], ["community", $t("게시물")]];
export async function channel(page, m, alive) {
  page.innerHTML = spinner;
  const path = location.pathname;
  const ucid = await resolveChannel(path);
  const tabM = path.match(/\/(videos|shorts|streams|playlists|community|search)$/);
  const tab = tabM ? tabM[1] : "";
  const c = await api(`/api/v1/channels/${ucid}`, { ttl: 600000 });
  if (!alive()) return;
  document.title = (c.author || "") + " - " + siteName();
  const av = pickThumb(c.authorThumbnails, 176);
  const banner = c.authorBanners?.length ? localUrl([...c.authorBanners].sort((a, b) => b.width - a.width)[0].url) : "";
  const base = `/channel/${ucid}`;
  const tabsAvail = new Set((c.tabs || ["videos", "shorts", "streams", "playlists"]).map((t) => t.toLowerCase()).filter((t) => t !== "shorts"));
  const sp = new URLSearchParams(location.search);
  page.innerHTML = `
    <div class="channel">
      ${banner ? `<div class="banner" style="background-image:url('${esc(banner)}')"></div>` : ""}
      <div class="ch-head">${avatar(av, "xxl")}
        <div class="ch-info"><h1>${esc(c.author)}${c.authorVerified ? icon("verified", "vf") : ""}</h1>
          <div class="s">${c.channelHandle ? `<b>${esc(c.channelHandle)}</b> • ` : ""}${esc($t("구독자 {0}명", fmtSubCount(c.subCount)))}${c.totalViews ? " • " + esc(fmtViews(c.totalViews)) : ""}</div>
          <div class="ch-desc">${esc((c.description || "").split("\n")[0].slice(0, 120))}${c.description ? ` <button class="more-about">${$t("더보기")}</button>` : ""}</div>
          <div class="ch-btns">${subBtn(ucid, c.author, av, true)}<a class="pill ghost" href="https://www.youtube.com/channel/${esc(ucid)}" target="_blank" rel="noopener">${icon("open")}</a></div>
        </div>
      </div>
      <div class="ctabs">${CTABS.filter(([k]) => !k || tabsAvail.has(k) || (k === "videos")).map(([k, l]) => `<a href="${base}${k ? "/" + k : ""}" data-nav class="${k === tab ? "on" : ""}">${l}</a>`).join("")}
        <form class="ch-search"><button type="button">${icon("search")}</button><input placeholder="${$t("검색")}" value="${esc(tab === "search" ? sp.get("query") || "" : "")}"></form></div>
      <div class="ch-body"></div>
    </div>`;
  $(".more-about", page)?.addEventListener("click", () => dialog(`<div class="dh"><b>${esc(c.author)}</b><button data-close>${icon("close")}</button></div>
    <div class="about">${linkify(c.description || "")}<hr><p>${c.joined ? $t("가입일: ") + new Date(c.joined * 1000).toLocaleDateString(LOCALE) : ""}</p><p>${c.totalViews ? fmtViews(c.totalViews) : ""}</p><p>youtube.com/channel/${esc(ucid)}</p></div>`));
  if (banner) bgFallback($(".banner", page), banner);
  const sf = $(".ch-search", page);
  sf.onsubmit = (e) => { e.preventDefault(); const v = sf.querySelector("input").value.trim(); if (v) navigate(`${base}/search?query=${encodeURIComponent(v)}`); };
  sf.querySelector("button").onclick = () => sf.classList.add("open") || sf.querySelector("input").focus();
  const body = $(".ch-body", page);

  if (tab === "") {
    const lv = norm(c.latestVideos || []);
    body.innerHTML = (lv.length ? `<h3 class="sec">${$t("최신 동영상")}</h3><div class="vgrid">${lv.slice(0, 12).map((v) => card(v, "grid")).join("")}</div>` : "") +
      (c.relatedChannels?.length ? `<h3 class="sec">${$t("추천 채널")}</h3><div class="chan-row">${c.relatedChannels.map((r) => `<a href="/channel/${esc(r.authorId)}" data-nav class="chan-mini">${avatar(pickThumb(r.authorThumbnails, 176), "xl")}<span>${esc(r.author)}</span></a>`).join("")}</div>` : "");
    fillProgress(body);
    if (!lv.length) body.innerHTML = empty("info", $t("아직 동영상이 없는 채널이에요"));
    return;
  }
  if (tab === "playlists") {
    body.innerHTML = `<div class="vgrid"></div>`;
    const g = $(".vgrid", body);
    let cont = "";
    const load = async () => {
      const r = await api(`/api/v1/channels/${ucid}/playlists${cont ? "?continuation=" + encodeURIComponent(cont) : ""}`, { ttl: 600000 });
      g.insertAdjacentHTML("beforeend", (r.playlists || []).map(playlistCard).join(""));
      cont = r.continuation;
      return !!cont;
    };
    if (await load()) infinite(g, load);
    if (!g.children.length) body.innerHTML = empty("playlists", $t("재생목록이 없어요"));
    return;
  }
  if (tab === "community") {
    body.innerHTML = spinner;
    try {
      const r = await api(`/api/v1/channels/${ucid}/community`, { ttl: 600000 });
      body.innerHTML = `<div class="posts">${(r.comments || []).map((p) => `<div class="post">${avatar(av, "sm")}<div><b>${esc(p.author)}</b> <span class="s">${esc(p.publishedText || "")}</span>
        <div class="pc">${safeHtml(p.contentHtml || esc(p.content))}</div>
        ${p.attachment?.imageThumbnails ? `<img class="pimg" loading="lazy" src="${esc(pickThumb(p.attachment.imageThumbnails, 600))}">` : ""}
        ${p.attachment?.type === "video" && p.attachment.videoId ? card(remember([normVideo(p.attachment)])[0], "row") : ""}
        <div class="s">${icon("like")} ${esc(p.likeCount ?? "")}</div></div></div>`).join("") || empty("chat", $t("게시물이 없어요"))}</div>`;
    } catch { body.innerHTML = empty("chat", $t("게시물을 불러오지 못했어요")); }
    return;
  }
  if (tab === "search") {
    const qq = sp.get("query") || "";
    body.innerHTML = `<div class="results"></div>`;
    const g = $(".results", body);
    let pg = 1;
    const load = async () => { const r = norm(await api(`/api/v1/channels/${ucid}/search?q=${encodeURIComponent(qq)}&page=${pg++}`, { ttl: 300000 })); append(g, r, "row"); return r.length > 0; };
    if (await load()) infinite(g, load);
    if (!g.children.length) body.innerHTML = empty("search", $t("검색결과가 없어요"));
    return;
  }
  const sort = sp.get("sort") || "newest";
  body.innerHTML = (tab !== "shorts" ? `<div class="chips small">${[["newest", $t("최신순")], ["popular", $t("인기순")], ["oldest", $t("날짜순")]].map(([k, l]) =>
    `<a class="chip ${k === sort ? "on" : ""}" href="${base}/${tab}?sort=${k}" data-nav>${l}</a>`).join("")}</div>` : "") + `<div class="vgrid ${tab === "shorts" ? "shorts-grid" : ""}"></div>`;
  const g = $(".vgrid", body);
  let cont = "";
  const load = async () => {
    const r = await api(`/api/v1/channels/${ucid}/${tab}?sort_by=${sort}${cont ? "&continuation=" + encodeURIComponent(cont) : ""}`, { ttl: 300000 });
    let list = norm(r.videos || []);
    if (tab === "shorts") list = list.map((v) => ({ ...v, short: true }));
    remember(list);
    append(g, list, tab === "shorts" ? "short" : "grid");
    if (tab === "shorts") sessionStorage.setItem("yt.shortsCtx", JSON.stringify($$("[data-vid]", g).map((x) => x.dataset.vid)));
    cont = r.continuation;
    return !!cont && list.length > 0;
  };
  if (await load()) infinite(g, load);
  if (!g.children.length) body.innerHTML = empty("info", $t("동영상이 없어요"));
}
const fmtSubCount = (n) => (n == null ? "?" : fmtShort(+n));

export async function loadPlaylist(id) {
  if (id === "WL" || id === "LL") {
    await state.libReady;
    const items = id === "WL" ? state.lib.wl : state.lib.likes;
    return { id, mine: true, title: id === "WL" ? $t("나중에 볼 동영상") : $t("좋아요 표시한 동영상"), author: $t("나"), videos: remember(items.map(normVideo)) };
  }
  if (id === "QUEUE") {
    const { queue } = await import("./core.js");
    return { id, mine: true, title: $t("현재 재생목록"), author: $t("나"), videos: remember(queue.get().map(normVideo)) };
  }
  if (/^HP/.test(id)) {
    const p = await lib("pl?id=" + encodeURIComponent(id), { ttl: 5000 });
    return { id, mine: true, title: p.title, author: $t("나"), updated: p.updated, videos: remember(p.items.map(normVideo)) };
  }
  if (/^RD/.test(id)) {
    const p = await api(`/api/v1/mixes/${id}`, { ttl: 600000 });
    return { id, title: p.title || $t("믹스"), author: "YouTube", videos: norm(p.videos || []) };
  }
  const p = await api(`/api/v1/playlists/${id}`, { ttl: 600000 });
  let videos = p.videos || [];
  for (let pg = 2; videos.length < (p.videoCount || 0) && pg <= 5; pg++) {
    const more = await api(`/api/v1/playlists/${id}?page=${pg}`, { ttl: 600000 }).catch(() => null);
    if (!more || !more.videos?.length) break;
    const seen = new Set(videos.map((v) => v.videoId));
    const add = more.videos.filter((v) => !seen.has(v.videoId));
    if (!add.length) break;
    videos = videos.concat(add);
  }
  return { id, title: p.title, author: p.author, authorId: p.authorId, desc: p.description, count: p.videoCount, views: p.viewCount, updated: p.updated, videos: norm(videos) };
}
export async function playlist(page, m, alive) {
  const id = new URLSearchParams(location.search).get("list");
  if (!id) return navigate("/feed/playlists", { replace: true });
  page.innerHTML = spinner;
  const p = await loadPlaylist(id);
  if (!alive()) return;
  document.title = (p.title || "") + " - " + siteName();
  const first = p.videos[0];
  const ctxParam = (v, i) => `&list=${encodeURIComponent(id)}&index=${i + 1}`;
  page.innerHTML = `<div class="plpage" ${p.mine ? `data-pl="${esc(id === "WL" ? "wl" : id === "LL" ? "likes" : id)}" data-ctx="pl"` : ""}>
    <aside class="pl-hero" style="--cover:url('${first ? thumb(first.id) : ""}')"><div class="pl-hero-in">
      ${first ? `<a href="/watch?v=${first.id}${ctxParam(first, 0)}" data-nav class="pl-cover"><img src="${thumb(first.id)}" alt=""><span>${$t("{0} 모두 재생", icon("play"))}</span></a>` : ""}
      <h1>${esc(p.title)}</h1>
      <div class="pl-by">${p.authorId ? `<a href="/channel/${esc(p.authorId)}" data-nav>${esc(p.author)}</a>` : esc(p.author || "")}</div>
      <div class="s">${$t("동영상 {0}개{1}{2}", p.count ?? p.videos.length, p.views ? " • " + fmtViews(p.views) : "", p.updated ? " • " + $t("{0} 업데이트", ago(p.updated)) : "")}</div>
      ${p.desc ? `<div class="pl-desc">${esc(p.desc)}</div>` : ""}
      <div class="pl-btns">
        ${first ? `<a class="pill white" href="/watch?v=${first.id}${ctxParam(first, 0)}" data-nav>${$t("{0} 모두 재생", icon("play"))}</a><button class="pill ghost shuf">${$t("{0} 셔플", icon("shuffle"))}</button>` : ""}
        ${p.mine && /^HP/.test(id) ? `<button class="pill ghost ren">${icon("notes")}</button><button class="pill ghost del">${icon("trash")}</button>` : ""}
      </div></div></aside>
    <div class="pl-list">${p.videos.map((v, i) => `<div class="plrow" data-vid="${esc(v.id)}"><span class="idx">${i + 1}</span>${card(v, "row", ctxParam(v, i)).replace('class="card row"', 'class="card row slim"')}</div>`).join("") || empty("playlists", $t("재생목록에 동영상이 없어요"))}</div></div>`;
  if (!PUBLIC && /^HP/.test(id) && ["127.0.0.1", "localhost", "[::1]"].includes(location.hostname)) {
    lib("youtube-account", { quiet: true }).then((account) => {
      if (!alive() || !account.sync) return;
      const send = el('<button class="pill ghost">Sync with YouTube Music</button>');
      $(".pl-btns", page).append(send);
      send.onclick = async () => {
        send.disabled = true;
        try {
          const result = await lib("youtube-account", { method: "POST", body: { action: "send-playlist", playlist: id } });
          toast("Playlist linked to YouTube Music", "Open in YouTube Music", () => {
            window.open("https://music.youtube.com/playlist?list=" + encodeURIComponent(result.id), "_blank", "noopener");
          });
        } catch (e) { toast(e.message); }
        finally { send.disabled = false; }
      };
    }).catch(() => {});
  }
  fillProgress(page);
  $(".shuf", page)?.addEventListener("click", () => {
    const i = Math.floor(Math.random() * p.videos.length);
    sessionStorage.setItem("yt.shuffle", id);
    navigate(`/watch?v=${p.videos[i].id}${ctxParam(p.videos[i], i)}`);
  });
  $(".del", page)?.addEventListener("click", async () => {
    if (!confirm(`${$t("\"{0}\" 재생목록을 삭제할까요?", p.title)}`)) return;
    await lib("pl/del", { method: "POST", body: { id } });
    delete state.lib.playlists[id];
    toast($t("재생목록을 삭제했어요"));
    navigate("/feed/playlists", { replace: true });
  });
  $(".ren", page)?.addEventListener("click", async () => {
    const t = prompt($t("새 이름"), p.title);
    if (!t || !t.trim()) return;
    const r = await lib("pl/rename", { method: "POST", body: { id, title: t.trim() } });
    state.lib.playlists[id] = r.playlist;
    $(".pl-hero h1", page).textContent = t.trim();
  });
}

const groups = () => state.lib.groups || [];
const groupText = (list) => list.map((g) => [`# ${g.name}`, ...g.channels.filter((id) => state.lib.subs[id])
  .map((id) => `${state.lib.subs[id].name} - https://www.youtube.com/channel/${id}`)].join("\n")).join("\n\n");

async function saveGroups(next) {
  try {
    state.lib.groups = (await lib("groups", { method: "POST", body: { groups: next } })).groups;
    dropCache("/yt/feed");
    return true;
  } catch (ex) { toast(ex.message); return false; }
}

async function groupDownload(body) {
  try {
    const r = await api("/api/p/yt/groups/download", { method: "POST", body });
    if (body.stop) return toast("Download stopped");
    toast(`Downloading to ${r.dir}`);
  } catch (ex) { toast(ex.message); }
}

function groupMembers(name, done) {
  const picked = new Set(groups().find((g) => g.name === name)?.channels || []);
  const subs = Object.entries(state.lib.subs).sort((a, b) => a[1].name.localeCompare(b[1].name, LANG));
  const d = dialog(`<h3>${esc(name)}</h3><input class="gfind" placeholder="Find a channel" aria-label="Find a channel">
    <div class="gpick">${subs.map(([id, s]) => `<label><input type="checkbox" value="${esc(id)}"${picked.has(id) ? " checked" : ""}><span>${esc(s.name)}</span></label>`).join("")}</div>
    <div class="gbar"><button class="pill ghost" data-close>Cancel</button><button class="pill gsave">Save</button></div>`);
  $(".gfind", d.box).oninput = (e) => {
    const q = e.target.value.trim().toLowerCase();
    for (const row of $$(".gpick label", d.box)) row.hidden = !row.textContent.toLowerCase().includes(q);
  };
  $(".gsave", d.box).onclick = async () => {
    const channels = $$(".gpick input:checked", d.box).map((x) => x.value);
    if (await saveGroups(groups().map((g) => (g.name === name ? { name, channels } : g)))) { d.close(); done(); }
  };
}

function groupsSection(box, redraw) {
  box.innerHTML = `<div class="gbar"><h3>Groups</h3><button class="pill ghost gnew">New group</button>${groups().length ? '<button class="pill ghost gshare">Copy all</button>' : ""}</div>
    ${groups().map((g, i) => `<div class="gbar" data-i="${i}"><a href="/feed/subscriptions?g=${encodeURIComponent(g.name)}" data-nav>${esc(g.name)} (${g.channels.filter((id) => state.lib.subs[id]).length})</a>
      <button class="pill ghost gedit">Channels</button><button class="pill ghost gname">Rename</button><button class="pill ghost gcopy">Copy</button><button class="pill ghost gdel">Delete</button></div>`).join("")}`;
  const taken = (n) => groups().some((g) => g.name === n);
  $(".gnew", box).onclick = async () => {
    const name = (prompt("Group name") || "").trim().slice(0, 60);
    if (name && !taken(name) && await saveGroups([...groups(), { name, channels: [] }])) groupMembers(name, redraw);
  };
  if ($(".gshare", box)) $(".gshare", box).onclick = () => copy(groupText(groups()));
  for (const row of $$("[data-i]", box)) {
    const g = groups()[+row.dataset.i];
    $(".gedit", row).onclick = () => groupMembers(g.name, redraw);
    $(".gcopy", row).onclick = () => copy(groupText([g]));
    $(".gname", row).onclick = async () => {
      const name = (prompt("New name", g.name) || "").trim().slice(0, 60);
      if (name && !taken(name) && await saveGroups(groups().map((x) => (x === g ? { ...g, name } : x)))) redraw();
    };
    $(".gdel", row).onclick = async () => {
      if (confirm(`Delete the group "${g.name}"? The channels stay subscribed.`) && await saveGroups(groups().filter((x) => x !== g))) redraw();
    };
  }
}

export async function subscriptions(page, m, alive) {
  await state.libReady;
  const group = groups().find((g) => g.name === new URLSearchParams(location.search).get("g"));
  const subs = Object.entries(state.lib.subs).filter(([id]) => !group || group.channels.includes(id));
  const chip = (name, label) => `<a href="/feed/subscriptions${name ? "?g=" + encodeURIComponent(name) : ""}" data-nav class="${(group?.name || "") === name ? "on" : ""}">${esc(label)}</a>`;
  page.innerHTML = `<div class="feedhead"><h2>${$t("최신순")}</h2><a class="pill ghost" href="/feed/channels" data-nav>${$t("관리")}</a></div>
    ${groups().length ? `<div class="ctabs">${chip("", "All")}${groups().map((g) => chip(g.name, g.name)).join("")}</div>` : ""}
    ${group && !PUBLIC ? '<div class="gbar"><button class="pill ghost gdl" data-mode="new">Download new</button><button class="pill ghost gdl" data-mode="all">Download all</button><button class="pill ghost gstop">Stop</button><span class="sub gstat" role="status"></span></div>' : ""}
    <div class="sub-strip">${subs.slice(0, 30).map(([id, s]) => `<a href="/channel/${esc(id)}" data-nav>${avatar(s.thumb, "md")}<span>${esc(s.name)}</span></a>`).join("")}</div>
    ${settings.twitchEnabled && !PUBLIC ? '<div class="twitch-subscriptions"></div>' : ""}
    <div class="shorts-shelf" hidden></div>${grid()}`;
  for (const b of $$(".gdl", page)) b.onclick = () => {
    if (b.dataset.mode === "new" || confirm(`Download every video of every channel in "${group.name}"? This can use a lot of storage.`))
      groupDownload({ name: group.name, mode: b.dataset.mode });
  };
  if ($(".gstop", page)) {
    $(".gstop", page).onclick = () => groupDownload({ stop: true });
    const poll = setInterval(async () => {
      if (!alive()) return clearInterval(poll);
      const s = await api("/api/p/yt/groups/download", { quiet: true }).catch(() => null);
      const out = $(".gstat", page);
      if (s && out) out.textContent = s.running ? `${s.name}: ${s.done} of ${s.total || "?"}` : s.name ? s.full ? `${s.name} stopped, less than 10 GB left on this PC` : `${s.name} finished${s.failed ? `, ${s.failed} failed` : ""}` : "";
    }, 3000);
    pageCleanup.push(() => clearInterval(poll));
  }
  const twitch = $(".twitch-subscriptions", page);
  if (twitch) savedTwitchLinks(twitch);
  const box = $(".vgrid", page);
  if (!subs.length) { box.outerHTML = empty("subs", $t("구독한 채널이 없어요"), `<a class="pill" href="/feed/channels" data-nav>${$t("구독 가져오기")}</a>`); return; }
  box.innerHTML = skel();
  const f = await lib(group && !PUBLIC ? "feed?g=" + encodeURIComponent(group.name) : "feed", { ttl: 60000 });
  if (!alive()) return;
  box.innerHTML = "";
  const all = feedNorm(f.items);
  const vids = all.filter((v) => !v.short);
  const shorts = all.filter((v) => v.short).slice(0, 12);
  if (shorts.length) {
    const sh = $(".shorts-shelf", page);
    sh.hidden = false;
    sh.innerHTML = `<div class="shelf-h">${icon("shorts", "red")}<b>Shorts</b></div><div class="shorts-row">${shorts.map((v) => card(v, "short")).join("")}</div>`;
    sessionStorage.setItem("yt.shortsCtx", JSON.stringify(shorts.map((v) => v.id)));
  }
  let i = 0;
  const step = () => { append(box, vids.slice(i, i + 30), "grid"); i += 30; return i < vids.length; };
  step();
  infinite(box, async () => step());
  if (!vids.length) box.outerHTML = empty("subs", f.updating ? $t("구독 채널의 새 영상을 모으는 중이에요. 잠시 뒤 새로고침해 주세요.") : $t("새 영상이 없어요"));
}

export async function channelsMgr(page) {
  await state.libReady;
  const draw = () => {
    const subs = Object.entries(state.lib.subs).sort((a, b) => a[1].name.localeCompare(b[1].name, LANG));
    page.innerHTML = `<div class="narrow-page"><h2>${$t("구독 채널 {0}개", subs.length)}</h2>
      <div class="imp"><button class="pill ghost file">${$t("{0} 파일에서 가져오기", icon("upload"))}</button>
      <button class="pill ghost exp">${$t("{0} 내보내기", icon("download"))}</button>
      <input type="file" class="impfile" hidden multiple accept=".json,.csv,.opml,.xml,.db,.txt,.html">
      <form class="addch"><input placeholder="${$t("채널 주소나 @핸들 (예: @MBCNEWS11)")}"><button class="pill">${$t("추가")}</button></form></div>
      ${PUBLIC ? `<p class="sub pub-note">${GUEST ? $t("로그인하지 않았어요. 구독과 기록은 이 브라우저에만 저장돼요. 로그인하면 계정에 저장돼서 다른 기기에서도 이어져요.") + ` <a href="/login?r=${encodeURIComponent(location.pathname + location.search)}">${$t("로그인")}</a>` : $t("공개 서버예요. 구독과 기록은 이 브라우저에만 저장되고 서버에는 남지 않아요. 브라우저 데이터를 지우면 사라지니 가끔 내보내기로 백업해 두세요.")}</p>` : ""}
      <p class="sub imp-hint">${$t("구글 Takeout (구독 CSV, 시청 기록), Invidious, NewPipe, FreeTube, OPML, TubeHaus 백업 파일을 가져올 수 있어요")}</p>
      <div class="groups"></div>
      <div class="chlist">${subs.map(([id, s]) => `<div class="chrow"><a href="/channel/${esc(id)}" data-nav>${avatar(s.thumb, "md")}<span>${esc(s.name)}</span></a>${subBtn(id, s.name, s.thumb)}</div>`).join("") || `<p class='sub'>${$t("아직 없어요")}</p>`}</div></div>`;
    if (!PUBLIC) groupsSection($(".groups", page), draw);
    $(".file", page).onclick = () => $(".impfile", page).click();
    $(".impfile", page).onchange = async (e) => { if (await importFiles(e.target.files)) draw(); };
    $(".exp", page).onclick = exportDialog;
    $(".addch", page).onsubmit = async (e) => {
      e.preventDefault();
      const v = $(".addch input", page).value.trim();
      if (!v) return;
      try {
        let path = v.replace(/^https?:\/\/(www\.|m\.)?youtube\.com/, "");
        if (!path.startsWith("/")) path = v.startsWith("@") ? "/" + v : v.startsWith("UC") ? "/channel/" + v : "/@" + v;
        const ucid = await resolveChannel(path);
        const c = await api(`/api/v1/channels/${ucid}`, { ttl: 600000 });
        const { setSub } = await import("./core.js");
        await setSub(ucid, c.author, pickThumb(c.authorThumbnails, 176), true);
        draw();
      } catch (ex) { toast(ex.message); }
    };
  };
  draw();
}
export function exportDialog() {
  const f = (fmt, label, desc) => PUBLIC
    ? `<button class="exp-row" data-fmt="${fmt}"><b>${label}</b><span>${desc}</span></button>`
    : `<a class="exp-row" href="/api/p/yt/export?format=${fmt}" download><b>${label}</b><span>${desc}</span></a>`;
  const { box } = dialog(`<div class="dh"><b>${$t("데이터 내보내기")}</b><button data-close>${icon("close")}</button></div>
    <div class="exp-list">
      ${f("tubehaus", "Hikari backup", $t("구독, 시청 기록, 이어보기, 재생목록, 좋아요까지 전부. 그대로 다시 가져올 수 있어요"))}
      ${f("invidious", $t("Invidious 형식"), $t("구독, 시청 기록, 재생목록. Invidious 와 그 앱들에서 가져올 수 있어요"))}
      ${f("csv", "CSV", $t("구독 목록 (구글 Takeout 과 같은 형식)"))}
      ${f("opml", "OPML", $t("구독 목록 (RSS 리더용)"))}
    </div>`);
  box.querySelectorAll("button.exp-row").forEach((b) => (b.onclick = async () => {
    const r = await fetch("/api/p/yt/export", { method: "POST", credentials: "same-origin", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ format: b.dataset.fmt, lib: localLibrary() }) });
    const name = (r.headers.get("Content-Disposition") || "").match(/filename="([^"]+)"/)?.[1] || "hikari-export";
    const a = el(`<a href="${URL.createObjectURL(await r.blob())}" download="${esc(name)}" hidden></a>`);
    document.body.append(a); a.click(); a.remove();
  }));
}
function slimTakeout(text) {
  if (text.length >= 8e6 && /^\s*\[/.test(text)) {
    try { const a = JSON.parse(text); if (Array.isArray(a) && a[0] && "titleUrl" in a[0]) return JSON.stringify(a.slice(0, 20000)); } catch { }
    return text;
  }
  if (text.length < 8e6 || !text.includes('<div class="content-cell') || !text.includes("youtube.com/watch?v=")) return text;
  const out = [];
  let pos = 0;
  while (out.length < 20000) {
    const i = text.indexOf('<div class="content-cell', pos);
    if (i < 0) break;
    const k = text.indexOf("</div>", i);
    if (k < 0) break;
    pos = k + 6;
    const cell = text.slice(i, pos);
    if (cell.includes("youtube.com/watch?v=")) out.push(cell);
  }
  return out.length ? "<html><body>" + out.join(" ") + "</body></html>" : text;
}
export async function importFile(file) { return importFiles(file ? [file] : []); }
export async function importFiles(files) {
  files = [...(files || [])];
  if (!files.length) return false;
  toast($t("가져오는 중..."));
  const sum = { subs: 0, playlists: 0, hist: 0 };
  let ok = 0, err = null;
  for (const file of files) {
    try {
      const res = await lib("import", { method: "POST", body: { name: file.name, text: slimTakeout(await file.text()) } });
      for (const k in sum) sum[k] += res[k] || 0;
      ok++;
    } catch (e) { err = e; }
  }
  if (!ok) { toast(err ? err.message : ""); return false; }
  await loadLib();
  dropCache("/yt/");
  toast($t("가져왔어요: 구독 {0}개, 재생목록 {1}개, 시청 기록 {2}개", sum.subs, sum.playlists, sum.hist));
  return true;
}
export async function history(page, m, alive) {
  page.innerHTML = `<div class="histpage"><div class="hist-main" data-ctx="hist"><h2>${$t("시청 기록")}</h2><div class="results"></div></div>
    <aside class="hist-side"><form class="hs">${icon("search")}<input placeholder="${$t("시청 기록 검색")}"></form>
      <button class="side-btn clear">${$t("{0} 모든 시청 기록 지우기", icon("trash"))}</button>
      </aside></div>`;
  const box = $(".results", page);
  let off = 0, q = "";
  const groupName = (at) => {
    const d = new Date(at * 1000), now = new Date();
    const days = Math.floor((new Date(now.toDateString()) - new Date(d.toDateString())) / 86400000);
    return days === 0 ? $t("오늘") : days === 1 ? $t("어제") : days < 7 ? d.toLocaleDateString(LOCALE, { weekday: "long" }) : d.toLocaleDateString(LOCALE, { year: now.getFullYear() === d.getFullYear() ? undefined : "numeric", month: "long", day: "numeric" });
  };
  let lastGroup = "";
  const load = async () => {
    const r = await lib(`hist?n=40&o=${off}&q=${encodeURIComponent(q)}`);
    off += r.items.length;
    const html = r.items.map((h) => {
      const g = groupName(h.at);
      const v = remember([normVideo(h)])[0];
      const head = g !== lastGroup ? `<h3 class="sec">${esc(g)}</h3>` : "";
      lastGroup = g;
      return head + card(v, "row");
    }).join("");
    box.insertAdjacentHTML("beforeend", html);
    fillProgress(box);
    return r.items.length === 40;
  };
  const restart = async () => { off = 0; lastGroup = ""; box.innerHTML = ""; while (pageCleanup.length) pageCleanup.pop()(); $$(".sentinel", page).forEach((s) => s.remove()); if (await load()) infinite(box, load); if (!box.children.length) box.innerHTML = empty("history", q ? $t("검색결과가 없어요") : $t("시청 기록이 없어요")); };
  await restart();
  $(".hs", page).onsubmit = (e) => { e.preventDefault(); q = $(".hs input", page).value.trim(); restart(); };
  $(".clear", page).onclick = async () => {
    if (!confirm($t("모든 기기의 시청 기록을 지울까요? (이어보기 위치도 지워져요)"))) return;
    await lib("hist/del", { method: "POST", body: { all: true } });
    toast($t("시청 기록을 지웠어요"));
    restart();
  };

}

export async function you(page, m, alive) {
  await state.libReady;
  const [h, kp] = await Promise.all([lib("hist?n=20", { ttl: 15000 }).catch(() => ({ items: [] })), kept()]);
  if (!alive()) return;
  const keptList = Object.values(kp).map(keptVideo);
  const L = state.lib;
  const pls = Object.entries(L.playlists).sort((a, b) => (b[1].updated || 0) - (a[1].updated || 0));
  const row = (ic, title, sub, href) => `<a class="grow" href="${href}" data-nav><span class="gic">${icon(ic)}</span><span class="gtx"><b>${title}</b>${sub ? `<small>${esc(sub)}</small>` : ""}</span>${icon("right")}</a>`;
  const shelf = (title, href, list, kind = "grid") => `<section class="you-sec"><div class="you-h"><h3>${title}</h3>${href ? `<a class="pill ghost" href="${href}" data-nav>${$t("모두 보기")}</a>` : ""}</div>
    <div class="hrow">${list.length ? list.map((v) => card(v, kind)).join("") : `<p class='sub'>${$t("아직 없어요")}</p>`}</div></section>`;
  page.innerHTML = `<div class="youpage">
    <div class="you-top">${avatar(L.profile?.avatar || "", "xxl")}<div><h1>${L.profile?.name ? esc(L.profile.name) : $t("나")}</h1><div class="s">${$t("이 집 서버에 저장되어 모든 기기에서 같아요 · 구독 {0} · 재생목록 {1}", Object.keys(L.subs).length, pls.length)}</div></div></div>
    ${shelf($t("기록"), "/feed/history", remember(h.items.map(normVideo)).slice(0, 12))}
    <div class="rgroup">
      ${row("history", $t("기록"), "", "/feed/history")}
      ${row("later", $t("나중에 볼 동영상"), $t("동영상 {0}개{1}{2}", L.wl.length, "", ""), "/playlist?list=WL")}
      ${row("like", $t("좋아요 표시한 동영상"), $t("동영상 {0}개{1}{2}", L.likes.length, "", ""), "/playlist?list=LL")}
      ${row("playlists", $t("재생목록"), $t("재생목록 {0}개", pls.length), "/feed/playlists")}
      ${KEEP && !PUBLIC ? row("download", $t("서버에 보관한 동영상"), $t("동영상 {0}개{1}{2}", keptList.length, "", ""), "/feed/saved") : ""}
      ${row("subs", $t("구독 관리"), $t("구독 채널 {0}개", Object.keys(L.subs).length), "/feed/channels")}
      ${row("gear", $t("설정"), "", "/settings")}
    </div>
    <section class="you-sec"><div class="you-h"><h3>${$t("재생목록")}</h3><a class="pill ghost" href="/feed/playlists" data-nav>${$t("모두 보기")}</a></div>
      <div class="hrow">${[["WL", $t("나중에 볼 동영상"), L.wl], ["LL", $t("좋아요 표시한 동영상"), L.likes]].map(([id, t, items]) => playlistCard({ id, title: t, count: items.length, first: items[0]?.id, author: $t("비공개") })).join("")}
      ${pls.map(([id, p]) => playlistCard({ id, title: p.title, count: p.count, first: p.first, author: $t("비공개") })).join("")}</div></section>
    ${shelf($t("나중에 볼 동영상"), "/playlist?list=WL", remember(L.wl.map(normVideo)).slice(0, 12))}
    ${shelf($t("좋아요 표시한 동영상"), "/playlist?list=LL", remember(L.likes.map(normVideo)).slice(0, 12))}
    ${keptList.length ? shelf($t("서버에 보관한 동영상"), "/feed/saved", remember(keptList).slice(0, 12)) : ""}
  </div>`;
  fillProgress(page);
}
const keptVideo = (x) => normVideo({ videoId: x.id, title: x.title, author: x.author, authorId: x.authorId, lengthSeconds: x.len });
export async function saved(page, m, alive) {
  const r = await api("/api/p/yt/saved", { quiet: true }).catch(() => ({ items: [], used: 0, max: 0 }));
  if (!alive()) return;
  const gb = (n) => (n / 1e9).toFixed(n >= 1e10 ? 0 : 1) + " GB";
  page.innerHTML = `<div class="feedhead"><h2>${$t("서버에 보관한 동영상")}</h2><span class="sub">${$t("{0} / {1} 사용", gb(r.used || 0), gb(r.max || 0))}</span></div>
    ${r.items.length ? `<div class="vgrid">${r.items.map((x) => `<div class="keptv">${card(remember([keptVideo(x)])[0], "grid")}
      <div class="keptm"><small>${x.height ? x.height + "p · " : ""}${gb(+x.size || 0)}</small><button class="pill ghost kdel" data-id="${esc(x.id)}">${icon("trash")}${$t("삭제")}</button></div></div>`).join("")}</div>`
      : empty("download", $t("아직 없어요"), `<p class="sub">${$t("동영상의 오프라인 저장에서 '서버에 보관'을 고르면 여기에 남아요")}</p>`)}`;
  page.querySelectorAll(".kdel").forEach((b) => (b.onclick = async () => {
    if (!confirm($t("서버에서 이 동영상 파일을 지울까요?"))) return;
    b.disabled = true;
    try {
      await api("/api/p/yt/saved/del", { method: "POST", body: { id: b.dataset.id } });
      kept(true);
      b.closest(".keptv").remove();
      if (!page.querySelector(".keptv")) navigate("/feed/saved", { replace: true });
      toast($t("지웠어요"));
    } catch (e) { b.disabled = false; toast(e.message); }
  }));
  fillProgress(page);
}
export async function playlists(page) {
  await state.libReady;
  const L = state.lib;
  const pls = Object.entries(L.playlists).sort((a, b) => (b[1].updated || 0) - (a[1].updated || 0));
  page.innerHTML = `<div class="feedhead"><h2>${$t("재생목록")}</h2><button class="pill ghost newpl">${$t("{0} 새 재생목록", icon("add"))}</button></div><div class="vgrid">${
    [["WL", $t("나중에 볼 동영상"), L.wl], ["LL", $t("좋아요 표시한 동영상"), L.likes]].map(([id, t, items]) => playlistCard({ id, title: t, count: items.length, first: items[0]?.id, author: $t("비공개") })).join("") +
    pls.map(([id, p]) => playlistCard({ id, title: p.title, count: p.count, first: p.first, author: $t("비공개") })).join("")}</div>`;
  $(".newpl", page).onclick = async () => {
    const t = prompt($t("새 재생목록 이름"));
    if (!t || !t.trim()) return;
    const r = await lib("pl/new", { method: "POST", body: { title: t.trim() } });
    state.lib.playlists[r.id] = r.playlist;
    navigate(`/playlist?list=${r.id}`);
  };
}

export async function trending(page, m, alive) {
  const type = new URLSearchParams(location.search).get("type") || "";
  const tabs = [["", $t("지금 뜨는 실시간")], ["gaming", $t("게임")], ["music", $t("음악")], ["news", $t("뉴스")]];
  page.innerHTML = `<div class="trend-head">${icon("trending", "big red")}<h1>${$t("인기 급상승")}</h1></div>
    <div class="ctabs">${tabs.map(([k, l]) => `<a href="/feed/trending${k ? "?type=" + k : ""}" data-nav class="${k === type ? "on" : ""}">${l}</a>`).join("")}</div><div class="results">${spinner}</div>`;
  let list;
  if (type === "music" || type === "news") {
    list = norm(await api(`/api/v1/search?q=${type === "music" ? $t("음악") : $t("뉴스")}&type=video&region=${REGION}&date=week&sort=views`, { ttl: 600000 }));
  } else list = norm(await api(`/api/v1/trending?region=${REGION}${type ? "&type=" + type : ""}`, { ttl: 600000 }));
  if (!alive()) return;
  const box = $(".results", page);
  box.innerHTML = list.map((v, i) => `<div class="rank"><b>${i + 1}</b>${card(v, "row")}</div>`).join("") || empty("info", $t("목록을 불러오지 못했어요"));
  fillProgress(box);
}

export function hashtag(page, m) {
  navigate(`/results?search_query=${encodeURIComponent("#" + decodeURIComponent(m[1]))}`, { replace: true });
}

function youtubeAccountSettings(page) {
  const actions = $(".youtube-account-actions", page);
  if (!actions) return;
  const status = $(".youtube-account-status", page);
  const localServer = ["127.0.0.1", "localhost", "[::1]"].includes(location.hostname);

  async function show(message) {
    const account = await lib("youtube-account", { quiet: true }).catch(() => null);
    status.textContent = message || (account?.linked ? account.name + (account.sync ? " · Music sync on" : "") :
      localServer ? "Link your YouTube Music session" : "Manage this connection in Hikari on your PC");
    actions.innerHTML = account?.linked ? `<button class="pill youtube-pull">Import music likes</button>
      ${localServer ? `<button class="pill ghost youtube-playlist">${account.sync ? "Import or link a playlist" : "Import a playlist"}</button>` : ""}
      ${localServer ? `<button class="pill ghost youtube-sync">${account.sync ? "Turn off music sync" : "Sync music likes and linked playlists"}</button>
        <button class="pill ghost youtube-unlink">Sign out</button>` : ""}` :
      localServer ? '<button class="pill youtube-link">Sign in</button>' : "";
    const pull = $(".youtube-pull", actions);
    const unlink = $(".youtube-unlink", actions);
    const link = $(".youtube-link", actions);
    if (pull) pull.onclick = async () => {
      pull.disabled = true;
      status.textContent = "Importing music likes…";
      try {
        const result = await lib("youtube-account", { method: "POST", body: { action: "pull" } });
        await loadLib();
        await show(`${result.imported} music likes imported`);
      } catch (e) {
        status.textContent = e.message;
      } finally {
        pull.disabled = false;
      }
    };
    const playlist = $(".youtube-playlist", actions);
    if (playlist) playlist.onclick = () => {
      const { box, close } = dialog(`<div class="dh"><b>Import from YouTube Music</b><button aria-label="Close" data-close>${icon("close")}</button></div>
        <form class="edit-profile"><label>Playlist link or ID<input name="playlist" required maxlength="300"></label>
          ${account.sync ? '<p class="sub">Playlists you can edit stay in sync with YouTube Music.</p>' : ""}
          <p class="sub" role="status"></p><button class="pill blue">Import music tracks</button></form>`, { cls: "narrow" });
      const form = $("form", box);
      form.elements.playlist.focus();
      form.onsubmit = async (event) => {
        event.preventDefault();
        const submit = $("button", form);
        submit.disabled = true;
        try {
          const result = await lib("youtube-account", { method: "POST", body: {
            action: "import-playlist", playlist: form.elements.playlist.value,
          } });
          await loadLib();
          close();
          navigate("/playlist?list=" + encodeURIComponent(result.id));
        } catch (e) {
          $("p[role=status]", form).textContent = e.message;
        } finally {
          submit.disabled = false;
        }
      };
    };
    const sync = $(".youtube-sync", actions);
    if (sync) sync.onclick = async () => {
      sync.disabled = true;
      try {
        await lib("youtube-account", { method: "POST", body: { action: "sync", enabled: !account.sync } });
        await show();
      } catch (e) {
        status.textContent = e.message;
        sync.disabled = false;
      }
    };
    if (unlink) unlink.onclick = async () => {
      try {
        await lib("youtube-account", { method: "POST", body: { action: "unlink" } });
        await show();
      } catch (e) { status.textContent = e.message; }
    };
    if (link) link.onclick = () => {
      const { box, close } = dialog(`<div class="dh"><b>Link YouTube</b><button aria-label="Close" data-close>${icon("close")}</button></div>
        <form class="edit-profile" autocomplete="off">
          <label>Cookie header from your signed-in YouTube Music session<input type="password" name="session" required maxlength="16384"></label>
          <label>Account index<input name="index" type="number" min="0" max="99" required value="0"></label>
          <p class="sub" role="status"></p>
          <button class="pill blue">Link account</button>
        </form>`, { cls: "narrow" });
      const form = $("form", box);
      form.elements.session.focus();
      form.onsubmit = async (event) => {
        event.preventDefault();
        const submit = $("button", form);
        submit.disabled = true;
        try {
          await lib("youtube-account", { method: "POST", body: {
            action: "link", cookie: form.elements.session.value, index: form.elements.index.value,
          } });
          close();
          await show();
        } catch (e) {
          $("p[role=status]", form).textContent = e.message;
        } finally {
          submit.disabled = false;
        }
      };
    };
  }

  void show();
}

export function settingsPage(page) {
  const S = settings;
  const sub = (t) => (t ? `<small>${t}</small>` : "");
  const sel = (k, opts) => `<span class="sx-sel"><select data-k="${k}">${opts.map(([v, l]) => `<option value="${v}" ${String(S[k]) === String(v) ? "selected" : ""}>${l}</option>`).join("")}</select>${icon("down", "sm")}</span>`;
  const BUF_STOPS = [0, 10, 20, 30, 60, 90, 120, 180, 300];
  const bufLabel = (s) => !s ? $t("자동") : s < 60 ? $t("{0}초", s) : $t("{0}분", s / 60);
  const seg = (k, opts) => `<div class="sx-seg" role="radiogroup">${opts.map(([v, l, ic]) => `<label><input type="radio" name="sx-${k}" data-k="${k}" value="${v}" ${String(S[k]) === String(v) ? "checked" : ""}><span>${ic ? icon(ic, "sm") : ""}${l}</span></label>`).join("")}</div>`;
  const tog = (k, label, s = "") => `<label class="sx-row"><span class="sx-tx"><b>${label}</b>${sub(s)}</span><input type="checkbox" class="sw" data-k="${k}" ${S[k] ? "checked" : ""}></label>`;
  const row = (label, ctl, s = "", cls = "") => `<div class="sx-row ${cls}"><span class="sx-tx"><b>${label}</b>${sub(s)}</span>${ctl}</div>`;
  const card = (id, ic, title, body) => `<section class="sx-card" id="sx-${id}" data-sx="${id}"><h3><span class="sx-ic">${icon(ic)}</span>${title}</h3><div class="sx-rows">${body}</div></section>`;
  const tile = (cls, ic, label, href = "") => href
    ? `<a class="sx-tile ${cls}" href="${href}" data-nav><span class="sx-ic">${icon(ic)}</span><b>${label}</b></a>`
    : `<button class="sx-tile ${cls}"><span class="sx-ic">${icon(ic)}</span><b>${label}</b></button>`;
  const plain = (t) => t.replace(/<svg[\s\S]*?<\/svg>/g, "").trim();
  const sections = [
    ["sync", "account", "Sync", `
      ${row("Library sync", '<button class="pill hikari-sync">Sync now</button>', '<span class="hikari-sync-status" role="status">Checking the PC library…</span>')}
      ${PUBLIC ? "" : '<div class="sx-row wide"><span class="sx-tx"><b>Hikari Music sync</b><small class="hikari-music-sync-status" role="status">Link local profiles through the Music sync hub on this PC.</small></span><div class="hikari-music-sync-actions"></div></div>'}
    `],
    ...(PUBLIC ? [] : [["youtube", "account", "YouTube account", `
      <div class="sx-row"><span class="sx-tx"><b>YouTube Music library</b><small class="youtube-account-status" role="status"></small></span>
        <div class="youtube-account-actions"></div>
      </div>`]]),
    ["updates", "download", "Updates", `
      ${row("Android releases", '<button class="pill hikari-update">Check release</button> <a class="pill" href="https://github.com/Shizum4/hikari-updates/releases" target="_blank" rel="noopener noreferrer">Release history</a>', '<span class="hikari-update-status" role="status">Checking the signed release feed…</span>')}
      ${row("Desktop website", "", "Served from your PC. Reload this page after a desktop update.")}
    `],
    ["language", "globe", langLabel(), `
      ${row(langLabel(), sel("lang", [["auto", $t("자동 (브라우저 언어)")], ...LANGS]))}
    `],
    ["look", "dark", $t("모양"), `
      ${row("Animation speed", sel("motion", [["system", "Follow device"], ["reduced", "Reduce motion"], ["normal", "Normal"], ["fast", "Fast"]]))}
      ${row($t("테마"), sel("theme", [["system", "System"], ["light", "Light"], ["dark", "Dark"], ["amoled", "AMOLED"]]), "Follow your device or pick a fixed appearance")}
      ${row("Accent color", `<div class="hikari-swatches" role="radiogroup" aria-label="Accent color">${ACCENTS.map(([id, label, light, dark]) =>
        `<label><input type="radio" data-k="accentName" name="hikari-accent" value="${id}" ${S.accentName === id ? "checked" : ""}><i style="--sample:${dark}"></i><span>${label}</span></label>`).join("")}</div>`, "", "wide")}
      ${tog("smart", $t("이 영상 한눈에"), $t("영상 아래에 자주 나오는 말과 중요한 순간 · 이 브라우저에서 자막으로 만들어요"))}
      ${tog("ambient", $t("앰비언트 모드"), $t("영상 색이 플레이어 뒤로 은은하게 번져요 (어두운 테마)"))}
      ${PUBLIC ? "" : tog("trTitles", $t("제목 번역"), $t("다른 글자로 쓰인 영상 제목을 내 언어로 보여줘요. 제목이 이 서버를 거쳐 번역기(구글)로 가요"))}
      ${tog("hideLogo", $t("로고 숨기기"))}
      ${tog("hideNotifications", "Hide notifications")}
      ${row($t("TV 모드"), seg("tv", [["auto", $t("자동")], ["on", $t("켜기")], ["off", $t("끄기")]]), $t("리모컨 방향키로 이동 · 큰 글씨 · 바꾸면 새로고침"), "wide")}`],
    ["navigation", "libr", "Navigation", '<div class="sx-tabs-editor"></div>'],
    ["play", "play", $t("재생"), `
      ${tog("calm", $t("차분 모드"), $t("홈은 구독 채널의 새 영상만, 쇼츠·인기·추천 영상은 숨기고, 자동재생은 끄고, 댓글은 눌러야 보여요"))}
      ${tog("autoplay", $t("자동재생"), $t("영상이 끝나면 다음 영상을 재생해요"))}
      ${tog("rememberSpeed", $t("재생 속도 기억"), $t("다음에 와도 고른 재생 속도를 그대로 써요"))}
      ${row($t("선호 화질"), sel("quality", [["auto", $t("최고 화질 (기본)")], ["4320", "8K (4320p)"], ["2160", "4K (2160p)"], ["1440", "1440p"], ["1080", "1080p"], ["720", "720p"], ["480", "480p"], ["360", "360p"]]), $t("화질을 알아서 낮추지 않고 이 화질로 고정해요 (영상에 없으면 그 아래 최고)"))}
      ${tog("dataSaver", $t("데이터 절약"), $t("480p 이하, 미리 받는 양을 줄여요"))}
      ${row($t("미리 받아 둘 시간"), `<span class="sx-range"><input type="range" min="0" max="${BUF_STOPS.length - 1}" step="1" data-buf value="${Math.max(0, BUF_STOPS.indexOf(+S.buffer || 0))}" aria-label="${$t("미리 받아 둘 시간")}"><output>${bufLabel(+S.buffer || 0)}</output></span>`, $t("끌어서 정해요. 길게 받아 두면 인터넷이 잠깐 끊겨도 멈추지 않아요. 화질이 높으면 브라우저 메모리가 허락하는 만큼만 받아요 (다음 영상부터)"))}
      ${IPHONE || IPAD ? tog("nativeIphone", $t("기기 기본 플레이어"), $t("iPhone·iPad 자체 플레이어로 재생해요. 다른 앱 위 PIP 와 AirPlay 가 되고, 화질은 선호 화질 하나로 정해져요 (다음 영상부터 적용)")) : ""}
      ${tog("resume", $t("이어서 보기"), $t("보던 곳부터 재생 (모든 기기 공유)"))}
      ${tog("miniplayer", $t("미니 플레이어"), $t("다른 페이지로 가도 작은 화면으로 계속 재생"))}
      ${tog("heatmap", $t("가장 많이 다시 본 장면"), $t("재생바 위에 사람들이 많이 다시 본 구간을 물결 모양으로 보여줘요"))}`],
    ["sound", "eq", $t("소리"), `
      ${tog("soundNorm", $t("음량 맞추기"), $t("유튜브가 알려 주는 영상마다의 음량으로, 큰 영상·곡은 줄여서 비슷한 크기로 들려요"))}
      ${row($t("이퀄라이저 · 효과"), `<button class="pill ghost sx-sound">${$t("열기")}</button>`, $t("프리셋과 10밴드 이퀄라이저, 스테레오 폭, 좌우 균형, 야간 모드"))}`],
    ...(PUBLIC ? [] : [["cast", "tv", "Hikari Connect", `
      ${tog("castReceive", $t("이 기기에서 받기"), $t("다른 기기가 'TV로 보내기'로 이 화면에 영상을 보낼 수 있어요 (TV 모드면 늘 켜짐)"))}
      ${row($t("이 기기 이름"), `<input class="sx-in" data-k="deviceName" maxlength="40" placeholder="${$t("예: 거실 TV")}" value="${esc(S.deviceName || "")}">`, $t("보낼 때 목록에 이렇게 보여요"))}`]]),
    ["cc", "cc", $t("자막"), `
      ${tog("captions", $t("자막 항상 표시"))}
      ${row($t("자막 언어"), sel("capLang", LANGS))}
      ${tog("autoTranslate", $t("자동 번역 자막"), $t("내 언어 자막이 없으면 서버가 번역한 자막을 써요"))}
      ${row($t("자막 크기"), seg("capSize", [[50, "50%"], [75, "75%"], [100, "100%"], [150, "150%"], [200, "200%"]]), "", "wide")}`],
    ["sb", "skip", $t("SponsorBlock · 싫어요 수"), `
      ${tog("sponsor", "SponsorBlock", $t("영상 속 협찬·광고 구간을 건너뛰어요 (sponsor.ajay.app, 영상 ID 앞 4글자만 보내요)"))}
      <div class="sx-cats${S.sponsor ? "" : " off"}">${Object.entries(SB_CATS).map(([k, [l, c]]) => `<label class="sx-cat"><input type="checkbox" data-cat="${k}" ${S.sponsorCats.includes(k) ? "checked" : ""}><i style="--c:${c}">${icon("check", "sm")}</i><span>${$t("{0} 자동 건너뛰기", l)}</span></label>`).join("")}</div>
      ${tog("dislikes", $t("싫어요 수 보기"), $t("Return YouTube Dislike 의 추정치"))}
      ${tog("dearrow", "DeArrow", $t("낚시성 제목과 썸네일을 사람들이 고친 것으로 바꿔요 (dearrow.ajay.app, 영상 ID 앞 4글자만 보내요)"))}
      ${tog("dearrowThumbs", $t("DeArrow 썸네일"), $t("사람들이 고른 장면을 썸네일로 써요 (이 서버를 거쳐 받아요)"))}`],
    ["data", "libr", $t("내 데이터"), `
      ${PUBLIC ? `<p class="sx-note">${$t(GUEST ? "로그인하지 않았어요. 구독과 기록은 이 브라우저에만 저장돼요. 로그인하면 계정에 저장돼서 다른 기기에서도 이어져요." : "공개 서버예요. 구독과 기록은 이 브라우저에만 저장되고 서버에는 남지 않아요. 브라우저 데이터를 지우면 사라지니 가끔 내보내기로 백업해 두세요.")}</p>` : ""}
      <div class="sx-tiles">
        ${tile("", "subs", $t("구독 관리 · 가져오기"), "/feed/channels")}
        ${tile("simp", "upload", plain($t("{0} 파일에서 가져오기", "")))}
        ${tile("sexp", "download", plain($t("{0} 내보내기", "")))}
        ${tile("unhide", "replay", $t("'관심 없음' {0}개 되돌리기", state.hidden.size))}
        ${tile("keys", "keyboard", $t("단축키"))}
        <a class="sx-tile sx-server" href="/y/server.html" hidden><span class="sx-ic">${icon("gear")}</span><b>${$t("서버 설정")}</b></a>
      </div><input type="file" class="simpfile" hidden multiple accept=".json,.csv,.opml,.xml,.db,.txt,.html">`],
  ];
  page.innerHTML = `<div class="settings sx sx-index">
    <div class="sx-title"><button class="sx-back" aria-label="Back" hidden>${icon("back")}</button><h2>${$t("설정")}</h2></div>
    <input class="sx-search" type="search" placeholder="Search settings" aria-label="Search settings">
    <nav class="sx-list" aria-label="Settings categories">${sections.map(([id, ic, t]) => `<button data-go="${id}">${icon(ic)}<span>${t}</span><span class="sx-chevron" aria-hidden="true">›</span></button>`).join("")}</nav>
    <div class="sx-main">${sections.map(([id, ic, t, body]) => card(id, ic, t, body)).join("")}</div>
  </div>`;
  editTabs($(".sx-tabs-editor", page), PUBLIC);
  modeReady.then(() => { const t = $(".sx-server", page); if (t) t.hidden = !SERVER_SETTINGS; });
  const nav = $(".sx-list", page), search = $(".sx-search", page), back = $(".sx-back", page);
  const cards = [...page.querySelectorAll(".sx-card")];
  function open(id) {
    for (const card of cards) card.hidden = card.dataset.sx !== id;
    nav.hidden = search.hidden = !!id;
    back.hidden = !id;
    if (id) {
      window.scrollTo(0, 0);
      $(".sx-card:not([hidden]) h3", page)?.scrollIntoView({ block: "nearest" });
    }
  }
  open("");
  nav.onclick = (event) => {
    const row = event.target.closest("[data-go]");
    if (row) open(row.dataset.go);
  };
  back.onclick = () => { open(""); search.focus(); };
  search.oninput = () => {
    const query = search.value.trim().toLowerCase();
    for (const item of nav.children) {
      const section = cards.find((card) => card.dataset.sx === item.dataset.go);
      item.hidden = !!query && !(section?.textContent || "").toLowerCase().includes(query);
    }
  };
  page.addEventListener("input", (e) => {
    if (e.target.dataset.buf != null) e.target.nextElementSibling.textContent = bufLabel(BUF_STOPS[+e.target.value] || 0);
  });
  page.addEventListener("change", (e) => {
    const t = e.target;
    if (t.dataset.buf != null) {
      S.buffer = BUF_STOPS[+t.value] || 0;
      toast($t("저장됨"));
      return;
    }
    if (t.dataset.cat) {
      const s = new Set(S.sponsorCats);
      t.checked ? s.add(t.dataset.cat) : s.delete(t.dataset.cat);
      S.sponsorCats = [...s];
      return;
    }
    const k = t.dataset.k;
    if (!k) return;
    S[k] = t.type === "checkbox" ? t.checked : /^\d+$/.test(t.value) && k !== "quality" ? +t.value : t.value;
    if (k === "rememberSpeed" && S.rememberSpeed) S.speed = +sessionStorage.getItem("yt.speed") || 1;
    if (k === "sponsor") $(".sx-cats", page).classList.toggle("off", !t.checked);
    if (k === "theme") page.querySelectorAll(".sx-systh").forEach((r) => r.classList.toggle("off", S.theme !== "system"));
    if (k === "lang" || k === "calm") return location.reload();
    toast($t("저장됨"));
  });
  $(".unhide", page).onclick = () => {
    state.hidden.clear();
    local.set("hidden", []);
    $(".unhide b", page).textContent = $t("'관심 없음' {0}개 되돌리기", 0);
    toast($t("되돌렸어요"));
  };
  youtubeAccountSettings(page);
  const musicActions = $(".hikari-music-sync-actions", page);
  if (musicActions) {
    const status = $(".hikari-music-sync-status", page);
    async function refreshBridge() {
      try {
        const link = await lib("hikari-music-sync?profiles=1", { quiet: true });
        status.textContent = link.profile
          ? `Linked to ${link.name}${link.syncAt ? " · Library synced" : " · Waiting for sync"}`
          : "Sync music likes and playlists with a local Hikari Music profile without YouTube sign-in.";
        const select = el('<select class="sx-sel" aria-label="Hikari Music profile"><option value="">Choose a profile</option></select>');
        for (const profile of link.profiles) select.add(new Option(profile.name || "Hikari Music", profile.id));
        select.value = link.profile;
        const button = el(`<button class="pill">${link.profile ? "Disconnect" : "Link profile"}</button>`);
        musicActions.replaceChildren(select, button);
        button.onclick = async () => {
          if (!link.profile && !select.value) { status.textContent = "Choose a Hikari Music profile first."; return; }
          button.disabled = true;
          try {
            await lib("hikari-music-sync", { method: "POST", body: { action: link.profile ? "unlink" : "link", profile: select.value } });
            await refreshBridge();
          } catch (error) { status.textContent = error.message; }
          finally { button.disabled = false; }
        };
      } catch {
        status.textContent = "Open this setting on the Hikari PC with the Hikari Music sync hub running.";
      }
    }
    void refreshBridge();
  }
  api("/api/p/auth/me", { quiet: true }).then((d) => {
    if (!d?.accounts || !d.user) return;
    const r = el(`<div class="sx-row sx-acct"><span class="sx-tx"><b>${esc($t("{0} 으로 로그인했어요", d.user))}</b></span><button class="pill ghost chpw">${$t("비밀번호 바꾸기")}</button><button class="pill ghost logout">${$t("로그아웃")}</button></div>`);
    $("#sx-data .sx-rows", page).prepend(r);
    $(".logout", r).onclick = async () => {
      await api("/api/p/auth/logout", { method: "POST", body: {} }).catch(() => { });
      location.href = "/login";
    };
    $(".chpw", r).onclick = () => {
      if ($(".pwform", page)) return $(".pwform input[name=old]", page).focus();
      const f = el(`<form class="pwform" autocomplete="on">
        <input type="text" name="username" autocomplete="username" value="${esc(d.user)}" hidden>
        <label>${$t("지금 비밀번호")}<input type="password" name="old" autocomplete="current-password" required></label>
        <label>${$t("새 비밀번호")}<input type="password" name="new" autocomplete="new-password" minlength="8" maxlength="200" required></label>
        <div class="pwbtns"><button class="pill ghost" type="button">${$t("취소")}</button><button class="pill" type="submit">${$t("저장")}</button></div></form>`);
      r.after(f);
      $("input[name=old]", f).focus();
      $(".pwbtns .ghost", f).onclick = () => f.remove();
      f.onsubmit = async (e) => {
        e.preventDefault();
        const b = $("button[type=submit]", f);
        b.disabled = true;
        try {
          await api("/api/p/auth/password", { method: "POST", quiet: true, body: { old: f.old.value, new: f.new.value } });
          f.remove();
          toast($t("비밀번호를 바꿨어요. 다른 기기에서는 로그아웃됐어요"));
        } catch (err) { toast(err.message); b.disabled = false; }
      };
    };
  }).catch(() => { });
  const syncStatus = $(".hikari-sync-status", page);
  const onSync = (event) => {
    syncStatus.textContent = event.detail ? `Synced at ${event.detail.toLocaleTimeString()}` : "Couldn’t reach your PC library.";
  };
  addEventListener("hikari:sync-status", onSync);
  pageCleanup.push(() => removeEventListener("hikari:sync-status", onSync));
  $(".hikari-sync", page).onclick = () => dispatchEvent(new Event("hikari:sync"));
  dispatchEvent(new Event("hikari:sync"));
  async function checkRelease() {
    const output = $(".hikari-update-status", page);
    if (!output) return;
    output.textContent = "Checking the signed release feed…";
    try {
      const release = await api("/api/p/hikari/update", { quiet: true });
      output.textContent = `Hikari ${release.version} is the current Android release.`;
    } catch (error) { output.textContent = error.message; }
  }
  $(".hikari-update", page).onclick = checkRelease;
  checkRelease();
  $(".sx-sound", page).onclick = async () => (await import("./soundui.js")).soundDialog();
  $(".simp", page).onclick = () => $(".simpfile", page).click();
  $(".simpfile", page).onchange = (e) => importFiles(e.target.files);
  $(".sexp", page).onclick = exportDialog;
  $(".keys", page).onclick = async () => (await import("./core.js")).keysDialog();
}
