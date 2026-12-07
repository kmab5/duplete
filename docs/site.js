(() => {
  "use strict";
  const $ = (q, el = document) => el.querySelector(q);
  const $$ = (q, el = document) => [...el.querySelectorAll(q)];
  const root = document.documentElement;
  const calm = matchMedia("(prefers-reduced-motion: reduce)").matches;
  const fine = matchMedia("(pointer: fine)").matches;
  const clamp = (v, a, b) => Math.min(b, Math.max(a, v));
  const lerp = (a, b, t) => a + (b - a) * t;

  /* ---------- theme ---------- */
  const themed = [];
  function paint() { themed.forEach(fn => fn()); }
  $("#theme").addEventListener("click", () => {
    const next = root.dataset.theme === "paper" ? "ink" : "paper";
    const apply = () => { root.dataset.theme = next; paint(); };
    try { localStorage.setItem("duplete-theme", next); } catch (e) {}
    if (document.startViewTransition && !calm) document.startViewTransition(apply); else apply();
  });

  /* ---------- top bar ---------- */
  const bar = $("#bar"), ink = $(".links-ink"), links = $$(".links a");
  const stick = () => bar.classList.toggle("is-stuck", scrollY > 12);
  addEventListener("scroll", stick, { passive: true }); stick();
  function moveInk(a) {
    if (!a) { ink.style.opacity = 0; return; }
    ink.style.opacity = 1; ink.style.width = a.offsetWidth + "px"; ink.style.transform = `translateX(${a.offsetLeft}px)`;
  }
  let here = null;
  links.forEach(a => {
    a.addEventListener("pointerenter", () => moveInk(a));
    a.addEventListener("focus", () => moveInk(a));
  });
  $(".links").addEventListener("pointerleave", () => moveInk(here));
  const spy = new IntersectionObserver(entries => entries.forEach(e => {
    if (!e.isIntersecting) return;
    here = links.find(a => a.getAttribute("href") === "#" + e.target.id) || null;
    links.forEach(a => a.classList.toggle("is-here", a === here));
    moveInk(here);
  }), { rootMargin: "-45% 0px -50% 0px" });
  ["try", "how", "sort", "get"].forEach(id => spy.observe(document.getElementById(id)));

  /* ---------- reveal ---------- */
  const seen = new IntersectionObserver(entries => entries.forEach(e => {
    if (!e.isIntersecting) return;
    e.target.classList.add("is-in"); seen.unobserve(e.target);
  }), { threshold: .12, rootMargin: "0px 0px -6% 0px" });
  $$(".reveal").forEach(el => {
    const peers = $$(":scope > .reveal", el.parentElement);
    el.style.setProperty("--i", Math.max(0, peers.indexOf(el)));
    seen.observe(el);
  });

  /* ---------- headline that keeps talking ---------- */
  const swap = $("#swap"), lines = ["keep the best.", "hear both.", "free the space.", "keep the best."];
  let line = 0;
  if (!calm) setInterval(() => {
    if (document.hidden) return;
    swap.classList.add("is-out");
    setTimeout(() => { line = (line + 1) % (lines.length - 1); swap.textContent = lines[line]; swap.classList.remove("is-out"); }, 460);
  }, 3800);

  /* ---------- pointer: magnets, tilt, glow ---------- */
  if (fine && !calm) {
    $$("[data-magnet]").forEach(el => {
      el.addEventListener("pointermove", e => {
        const r = el.getBoundingClientRect();
        el.style.transform = `translate(${(e.clientX - r.left - r.width / 2) * .22}px, ${(e.clientY - r.top - r.height / 2) * .3}px)`;
      });
      el.addEventListener("pointerleave", () => { el.style.transform = ""; });
    });
    $$("[data-tilt]").forEach(el => {
      const zone = el.parentElement;
      zone.addEventListener("pointermove", e => {
        const r = el.getBoundingClientRect();
        el.classList.add("is-live");
        el.style.setProperty("--ry", clamp((e.clientX - r.left) / r.width - .5, -1, 1) * 9 + "deg");
        el.style.setProperty("--rx", clamp((e.clientY - r.top) / r.height - .5, -1, 1) * -7 + "deg");
      });
      zone.addEventListener("pointerleave", () => { el.classList.remove("is-live"); el.style.setProperty("--ry", "0deg"); el.style.setProperty("--rx", "0deg"); });
    });
  }
  $$("[data-glow]").forEach(el => el.addEventListener("pointermove", e => {
    const r = el.getBoundingClientRect();
    el.style.setProperty("--mx", e.clientX - r.left + "px"); el.style.setProperty("--my", e.clientY - r.top + "px");
  }));

  /* ---------- sound: one loop per song, heard clean or as a rough copy ---------- */
  const LOOP = 8;
  const audio = { ctx: null, buffers: {}, src: null, clean: null, rough: null, started: 0, offset: 0, running: false, level: 0, analyser: null };
  async function render(root) {
    const rate = 44100, off = new OfflineAudioContext(2, rate * LOOP, rate);
    const out = off.createGain(); out.gain.value = .5; out.connect(off.destination);
    const scale = [0, 3, 7, 10, 12, 15, 19, 22], beat = LOOP / 32;
    const chords = [0, -4, -7, -2];
    for (let i = 0; i < 32; i++) {
      const chord = chords[Math.floor(i / 8)], step = scale[(i * 3 + (i % 5)) % scale.length];
      const t = i * beat, f = root * Math.pow(2, (chord + step) / 12);
      const o = off.createOscillator(), g = off.createGain(), pan = off.createStereoPanner();
      o.type = "triangle"; o.frequency.value = f * 2;
      g.gain.setValueAtTime(0, t); g.gain.linearRampToValueAtTime(.5, t + .012); g.gain.exponentialRampToValueAtTime(.001, t + beat * 2.6);
      pan.pan.value = Math.sin(i * 1.3) * .6;
      o.connect(g).connect(pan).connect(out); o.start(t); o.stop(t + beat * 2.8);
      if (i % 2 === 0) {       // a little air on top, which is what a rough copy loses
        const h = off.createOscillator(), hg = off.createGain();
        h.type = "sine"; h.frequency.value = f * 8;
        hg.gain.setValueAtTime(0, t); hg.gain.linearRampToValueAtTime(.09, t + .01); hg.gain.exponentialRampToValueAtTime(.001, t + beat * 1.4);
        h.connect(hg).connect(out); h.start(t); h.stop(t + beat * 1.5);
      }
      if (i % 8 === 0) {
        const b = off.createOscillator(), bg = off.createGain();
        b.type = "sawtooth"; b.frequency.value = root * Math.pow(2, chord / 12) / 2;
        const lp = off.createBiquadFilter(); lp.type = "lowpass"; lp.frequency.value = 420;
        bg.gain.setValueAtTime(0, t); bg.gain.linearRampToValueAtTime(.34, t + .05); bg.gain.setValueAtTime(.34, t + beat * 7); bg.gain.linearRampToValueAtTime(0, t + beat * 8);
        b.connect(lp).connect(bg).connect(out); b.start(t); b.stop(t + beat * 8);
      }
    }
    return off.startRendering();
  }
  function ensureAudio() {
    if (audio.ctx) return;
    const Ctx = window.AudioContext || window.webkitAudioContext;
    const ctx = audio.ctx = new Ctx();
    const master = ctx.createGain(); master.gain.value = .9;
    audio.analyser = ctx.createAnalyser(); audio.analyser.fftSize = 256;
    master.connect(audio.analyser); audio.analyser.connect(ctx.destination);
    audio.clean = ctx.createGain(); audio.clean.connect(master);
    // The rough path stands in for a low-bitrate copy: no top end, coarse steps.
    const lp = ctx.createBiquadFilter(); lp.type = "lowpass"; lp.frequency.value = 2300; lp.Q.value = .3;
    const crush = ctx.createWaveShaper(), curve = new Float32Array(1024);
    for (let i = 0; i < 1024; i++) curve[i] = Math.round((i / 512 - 1) * 9) / 9;
    crush.curve = curve;
    audio.rough = ctx.createGain(); audio.rough.gain.value = 0;
    audio.roughIn = lp; lp.connect(crush).connect(audio.rough).connect(master);
    audio.master = master;
  }
  const position = () => audio.running ? ((audio.ctx.currentTime - audio.started + audio.offset) % LOOP + LOOP) % LOOP : audio.offset;
  function route(rough, fast) {
    if (!audio.ctx) return;
    const t = audio.ctx.currentTime, d = fast ? .02 : .09;
    audio.clean.gain.setTargetAtTime(rough ? 0 : 1, t, d); audio.rough.gain.setTargetAtTime(rough ? 1.15 : 0, t, d);
  }
  async function start(song, at) {
    ensureAudio();
    if (audio.ctx.state === "suspended") await audio.ctx.resume();
    if (!audio.buffers[song.root]) audio.buffers[song.root] = await render(song.root);
    stop(true);
    const src = audio.src = audio.ctx.createBufferSource();
    src.buffer = audio.buffers[song.root]; src.loop = true;
    src.connect(audio.clean); src.connect(audio.roughIn);
    audio.master.gain.cancelScheduledValues(audio.ctx.currentTime);
    audio.master.gain.setTargetAtTime(.9, audio.ctx.currentTime, .04);
    audio.offset = at; audio.started = audio.ctx.currentTime; src.start(0, at); audio.running = true;
  }
  function stop(silent) {
    if (!audio.src) return;
    if (audio.running) audio.offset = position();
    const src = audio.src; audio.src = null; audio.running = false;
    if (silent) { try { src.stop(); } catch (e) {} return; }
    audio.master.gain.setTargetAtTime(0, audio.ctx.currentTime, .05);
    setTimeout(() => { try { src.stop(); } catch (e) {} }, 220);
  }

  /* ---------- quick review demo ---------- */
  const songs = [
    { title: "Paper Lanterns", root: 110, clues: ["Same song title and artist", "Likely same take", "Same album"],
      files: [{ name: "Mira Sol - Paper Lanterns.flac", dir: "Music/Mira Sol/", codec: "FLAC  921 kb/s", meta: "44.1 kHz  3:42  31.2 MB", mb: 31.2, rough: false },
              { name: "paper lanterns (1).mp3", dir: "Download/", codec: "MP3  128 kb/s", meta: "44.1 kHz  3:43  4.3 MB", mb: 4.3, rough: true }] },
    { title: "Low Tide", root: 130.81, clues: ["Exact file copy", "Same song title and artist"],
      files: [{ name: "Low Tide.m4a", dir: "Music/", codec: "AAC  256 kb/s", meta: "48 kHz  4:07  8.9 MB", mb: 8.9, rough: false },
              { name: "Low Tide copy.m4a", dir: "Download/telegram/", codec: "AAC  256 kb/s", meta: "48 kHz  4:07  8.9 MB", mb: 8.9, rough: false }] },
    { title: "Night Bus", root: 98, clues: ["Same title and performer", "Durations within 2 s"],
      files: [{ name: "07 Night Bus.mp3", dir: "Music/Okello/", codec: "MP3  96 kb/s", meta: "22 kHz  5:12  3.7 MB", mb: 3.7, rough: true },
              { name: "Okello - Night Bus (Remastered).flac", dir: "Download/", codec: "FLAC  1004 kb/s", meta: "48 kHz  5:12  39.1 MB", mb: 39.1, rough: false }] },
  ];
  const marks = songs.map(() => [false, false]);
  const qr = $("#qr"), cardsEl = $("#qr-cards"), note = $("#stage-note");
  let at = 0, side = 0, cards = [];
  const icon = { keep: '<svg viewBox="0 0 24 24"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>', remove: '<svg viewBox="0 0 24 24"><path d="M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13"/></svg>',
    play: '<svg viewBox="0 0 24 24"><path d="M8 5.5v13l11-6.5z" fill="currentColor" stroke="none"/></svg>' };
  const clock = s => Math.floor(s / 60) + ":" + String(Math.floor(s % 60)).padStart(2, "0");

  function build() {
    const song = songs[at];
    cardsEl.innerHTML = song.files.map((f, i) => `
      <div class="card ${i ? "card-b" : "card-a"}" data-i="${i}" role="button" tabindex="0" aria-label="Play version ${i ? "B" : "A"}, ${f.name}">
        <div class="card-head"><span class="card-letter">${i ? "B" : "A"}</span><span class="card-file">${f.name}<small>${f.dir}</small></span></div>
        <div class="card-body"><div class="card-info"><div class="card-song">${song.title}</div><div class="card-codec">${f.codec}</div><div class="card-meta">${f.meta}</div></div>
          <span class="card-play">${icon.play}<span class="levels"><i></i><i></i><i></i></span></span></div>
        <label class="seek"><input type="range" min="0" max="${LOOP}" step="0.01" value="0" disabled aria-label="Position in version ${i ? "B" : "A"}"><span>0:00</span></label>
        <div class="card-acts"><button type="button" class="decide keep" aria-label="Keep ${f.name}">${icon.keep}<span>keep</span></button>
          <button type="button" class="decide remove" aria-label="Remove ${f.name}">${icon.remove}<span>remove</span></button></div>
      </div>`).join("");
    cards = $$(".card", cardsEl);
    cards.forEach((card, i) => {
      const listen = e => { if (e.target.closest(".decide, .seek")) return; play(i); };
      card.addEventListener("click", listen);
      card.addEventListener("keydown", e => { if ((e.key === "Enter" || e.key === " ") && e.target === card) { e.preventDefault(); play(i); } });
      $(".keep", card).addEventListener("click", () => decide(i, false));
      $(".remove", card).addEventListener("click", () => decide(i, true));
      const range = $("input", card);
      range.addEventListener("input", () => { card.dataset.drag = "1"; showTime(card, +range.value); });
      range.addEventListener("change", () => { delete card.dataset.drag; if (audio.running) start(song, +range.value % LOOP); else audio.offset = +range.value % LOOP; });
    });
    $("#qr-clues").innerHTML = song.clues.map((c, i) => `<span style="--i:${i}">${c}</span>`).join("");
    $("#qr-group-title").textContent = song.title;
    $("#qr-group-meta").textContent = `${at + 1} of ${songs.length} · 2 versions`;
    $("#qr-progress").style.width = (at + 1) / songs.length * 100 + "%";
    $("#qr-prev").disabled = at === 0; $("#qr-next").disabled = at === songs.length - 1;
    sync();
  }
  function showTime(card, s) {
    const range = $("input", card);
    if (!card.dataset.drag) range.value = s;
    range.style.setProperty("--p", s / LOOP * 100 + "%"); $(".seek span", card).textContent = clock(s);
  }
  function sync() {
    cards.forEach((card, i) => {
      const marked = marks[at][i];
      card.dataset.state = marked ? "remove" : "keep";
      $(".keep", card).classList.toggle("is-on", !marked); $(".remove", card).classList.toggle("is-on", marked);
      const live = i === side && audio.running;
      card.classList.toggle("is-playing", live);
      $("input", card).disabled = !(i === side && audio.ctx);
      if (i !== side) showTime(card, 0);
    });
    qr.classList.toggle("is-running", audio.running);
    qr.classList.toggle("hint", !audio.ctx);
    $("#qr-play").setAttribute("aria-label", audio.running ? "Pause" : "Play");
    tally();
  }
  async function play(i) {
    const song = songs[at];
    note.style.opacity = 0;
    if (audio.running && i === side) { stop(); sync(); return; }
    const switching = audio.running;
    side = i;
    if (!switching) await start(song, audio.offset);
    route(song.files[i].rough, !switching);
    sync();
  }
  function decide(i, remove) {
    marks[at][i] = remove; sync();
  }
  function go(to) {
    to = clamp(to, 0, songs.length - 1);
    if (to === at) return;
    const was = audio.running, dir = to > at ? 1 : -1;
    cardsEl.style.setProperty("--dir", dir); cardsEl.classList.add("is-leaving");
    setTimeout(async () => {
      at = to; side = 0; audio.offset = 0;
      cardsEl.classList.remove("is-leaving"); cardsEl.classList.add("is-entering");
      build();
      if (was) { await start(songs[at], 0); route(songs[at].files[0].rough, true); sync(); } else stop(true);
      requestAnimationFrame(() => requestAnimationFrame(() => cardsEl.classList.remove("is-entering")));
    }, calm ? 0 : 260);
  }
  $("#qr-prev").addEventListener("click", () => go(at - 1));
  $("#qr-next").addEventListener("click", () => go(at + 1));
  $("#qr-group").addEventListener("click", () => go(at === songs.length - 1 ? 0 : at + 1));
  $("#qr-play").addEventListener("click", () => play(side));
  $("#qr-restart").addEventListener("click", () => { if (audio.running) start(songs[at], 0); else audio.offset = 0; });
  $("#qr-clean").addEventListener("click", () => document.querySelector(".tally").scrollIntoView({ behavior: calm ? "auto" : "smooth", block: "center" }));
  let dragX = null;
  cardsEl.addEventListener("pointerdown", e => { dragX = e.target.closest(".seek") ? null : e.clientX; });
  cardsEl.addEventListener("pointerup", e => { if (dragX !== null && Math.abs(e.clientX - dragX) > 60) go(at + (e.clientX < dragX ? 1 : -1)); dragX = null; });
  document.addEventListener("visibilitychange", () => { if (document.hidden && audio.running) { stop(); sync(); } });

  /* ---------- tally that follows the demo ---------- */
  const shown = { marked: 0, freed: 0, stay: 6 };
  function tween(el, key, to, format) {
    const from = shown[key], t0 = performance.now(), ms = calm ? 0 : 700;
    if (from === to) { el.textContent = format(to); return; }
    el.classList.add("bump"); setTimeout(() => el.classList.remove("bump"), 260);
    (function frame(now) {
      const t = ms ? clamp((now - t0) / ms, 0, 1) : 1, eased = 1 - Math.pow(1 - t, 4);
      shown[key] = lerp(from, to, eased); el.textContent = format(shown[key]);
      if (t < 1) requestAnimationFrame(frame); else shown[key] = to;
    })(t0);
  }
  function tally() {
    let marked = 0, freed = 0, total = 0;
    songs.forEach((song, s) => song.files.forEach((f, i) => { total++; if (marks[s][i]) { marked++; freed += f.mb; } }));
    tween($("#t-marked"), "marked", marked, v => Math.round(v));
    tween($("#t-freed"), "freed", freed, v => (v < .05 ? "0" : v.toFixed(1)) + " MB");
    tween($("#t-stay"), "stay", total - marked, v => Math.round(v));
    const clean = $("#qr-clean"); clean.hidden = marked === 0; $("#qr-clean-n").textContent = marked;
  }
  build();

  /* ---------- hero field: bars that follow the pointer and the music ---------- */
  const field = $("#field"), pen = field.getContext("2d");
  let pointer = { x: -1, y: -1 }, bars = [], tones = {}, visible = true;
  function readTones() {
    const css = getComputedStyle(root);
    tones = { accent: css.getPropertyValue("--accent").trim(), line: css.getPropertyValue("--line").trim() };
  }
  themed.push(readTones); readTones();
  function size() {
    const r = field.getBoundingClientRect(), dpr = Math.min(devicePixelRatio || 1, 2);
    field.width = r.width * dpr; field.height = r.height * dpr; pen.setTransform(dpr, 0, 0, dpr, 0, 0);
    const count = Math.floor(r.width / 14);
    bars = Array.from({ length: count }, (_, i) => bars[i] || { h: .1, seed: Math.random() * 9 });
  }
  addEventListener("resize", size); size();
  $(".hero").addEventListener("pointermove", e => { const r = field.getBoundingClientRect(); pointer = { x: e.clientX - r.left, y: e.clientY - r.top }; });
  $(".hero").addEventListener("pointerleave", () => { pointer = { x: -1, y: -1 }; });
  new IntersectionObserver(e => { visible = e[0].isIntersecting; }).observe(field);
  const spectrum = new Uint8Array(128);
  function draw(now) {
    requestAnimationFrame(draw);
    cards.forEach((card, i) => { if (i === side && audio.ctx) showTime(card, position()); });
    if (!visible || calm) return;
    const w = field.clientWidth, h = field.clientHeight, t = now / 1000;
    pen.clearRect(0, 0, w, h);
    if (audio.running) audio.analyser.getByteFrequencyData(spectrum);
    const gap = w / bars.length;
    bars.forEach((bar, i) => {
      const x = i * gap + gap / 2;
      const idle = .1 + .07 * Math.sin(t * .8 + bar.seed) + .05 * Math.sin(t * 1.7 + i * .35);
      const near = pointer.x < 0 ? 0 : Math.exp(-Math.pow((x - pointer.x) / 130, 2)) * .5;
      const sound = audio.running ? spectrum[Math.floor(i / bars.length * 70)] / 255 * .55 : 0;
      bar.h = lerp(bar.h, idle + near + sound, .09);
      const tall = bar.h * h * .62;
      pen.fillStyle = near > .05 || sound > .12 ? tones.accent : tones.line;
      pen.globalAlpha = clamp(.35 + near * 1.3 + sound, 0, .95);
      pen.beginPath(); pen.roundRect(x - 2, h * .56 - tall / 2, 4, tall, 2); pen.fill();
    });
    pen.globalAlpha = 1;
  }
  requestAnimationFrame(draw);

  /* ---------- how it works: steps drive the screenshot ---------- */
  const steps = $$(".step"), shotA = $("#shot-a"), shotB = $("#shot-b"), HOLD = 6000;
  let step = 0, front = shotA, timer = null, hovering = false;
  const shotUrl = name => `assets/screens/${name}-${root.dataset.theme === "paper" ? "light" : "dark"}.png`;
  function show(i, timed) {
    step = (i + steps.length) % steps.length;
    steps.forEach((b, n) => { b.classList.toggle("is-on", n === step); b.classList.remove("is-timed"); b.setAttribute("aria-current", n === step ? "step" : "false"); });
    const back = front === shotA ? shotB : shotA, url = shotUrl(steps[step].dataset.shot);
    const flip = () => { back.alt = steps[step].querySelector("b").textContent + " in Duplete"; back.classList.add("is-on"); front.classList.remove("is-on"); front.alt = ""; front = back; };
    if (!front.getAttribute("src")) { front.src = url; } else if (!front.src.endsWith(url)) { back.onload = flip; back.src = url; if (back.complete) flip(); }
    clearTimeout(timer);
    if (timed && !calm) {
      steps[step].style.setProperty("--hold", HOLD + "ms"); void steps[step].offsetWidth; steps[step].classList.add("is-timed");
      timer = setTimeout(() => { if (!hovering && !document.hidden) show(step + 1, true); else show(step, true); }, HOLD);
    }
  }
  steps.forEach((b, n) => b.addEventListener("click", () => show(n, false)));
  $("#steps").addEventListener("pointerenter", () => { hovering = true; });
  $("#steps").addEventListener("pointerleave", () => { hovering = false; show(step, true); });
  themed.push(() => { front.src = shotUrl(steps[step].dataset.shot); });
  new IntersectionObserver(e => { if (e[0].isIntersecting) show(step, true); else clearTimeout(timer); }, { threshold: .3 }).observe($("#how"));
  show(0, false);

  /* ---------- matching: a folder that sorts itself ---------- */
  const tunes = [
    ["Mira Sol - Paper Lanterns.flac", "FLAC 921", 0, 1], ["Low Tide copy.m4a", "AAC 256", 1, 0], ["07 Night Bus.mp3", "MP3 96", 2, 0],
    ["paper lanterns (1).mp3", "MP3 128", 0, 0], ["Okello - Night Bus (Remastered).flac", "FLAC 1004", 2, 1], ["Low Tide.m4a", "AAC 256", 1, 1],
    ["Paper Lanterns (Live at the Roundhouse).mp3", "MP3 320", 0, 1], ["03 - Paper Lanterns.mp3", "MP3 320", 0, 0], ["night_bus_final_FINAL.wav", "PCM 1411", 2, 0],
  ];
  const heads = [["Paper Lanterns", ["4 versions", "same title and artist", "one live take kept apart"]], ["Low Tide", ["2 versions", "exact file copy"]], ["Night Bus", ["3 versions", "title from the filename", "durations within 2 s"]]];
  const pile = $("#pile");
  let sorted = false;
  function layPile() {
    const before = new Map($$(".tune", pile).map(el => [el.dataset.id, el.getBoundingClientRect()]));
    const row = ([name, q, , best], id) => `<div class="tune${best ? " best" : ""}" data-id="${id}"><span>${name}</span><span>${q}</span></div>`;
    const indexed = tunes.map((t, id) => [t, id]);
    pile.classList.toggle("is-sorted", sorted);
    pile.innerHTML = heads.map(([title, clues], g) => {
      const mine = indexed.filter(([t]) => t[2] === g);
      return `<div class="tune-group" style="order:${sorted ? g : 0}"><div class="tune-title"><div><b>${title}</b>${clues.map(c => `<span>${c}</span>`).join("")}</div></div>` +
        (sorted ? mine.map(([t, id]) => row(t, id)).join("") : "") + `</div>`;
    }).join("") + (sorted ? "" : indexed.map(([t, id]) => row(t, id)).join(""));
    if (calm) return;
    $$(".tune", pile).forEach((el, n) => {       // FLIP: start where the row was, then let it travel
      const was = before.get(el.dataset.id); if (!was) { el.animate([{ opacity: 0, transform: "translateY(14px)" }, { opacity: 1, transform: "none" }], { duration: 600, delay: n * 45, easing: "cubic-bezier(.22,.8,.24,1)", fill: "backwards" }); return; }
      const now = el.getBoundingClientRect();
      el.animate([{ transform: `translate(${was.left - now.left}px, ${was.top - now.top}px)` }, { transform: "none" }],
        { duration: 850 + n * 30, delay: n * 28, easing: "cubic-bezier(.3,1.2,.4,1)", fill: "backwards" });
    });
  }
  $("#sort-go").addEventListener("click", () => { sorted = true; layPile(); $("#sort-go").hidden = true; $("#sort-back").hidden = false; });
  $("#sort-back").addEventListener("click", () => { sorted = false; layPile(); $("#sort-go").hidden = false; $("#sort-back").hidden = true; });
  layPile();

  /* ---------- download: real links and sizes from the latest release ---------- */
  const lede = $("#get-lede"), base = lede.textContent;
  const about = { universal: "Works on every phone. Pick this one if you’re unsure.", "arm64-v8a": "For nearly every phone made since 2017.",
    "armeabi-v7a": "For older phones with a 32-bit processor.", x86_64: "For emulators and Intel Chromebooks.", x86: "For older 32-bit emulators." };
  function say(text) { if (lede.textContent === text) return; lede.style.opacity = 0; setTimeout(() => { lede.textContent = text; lede.style.opacity = 1; }, 200); }
  lede.style.transition = "opacity .25s ease";
  $$(".apk").forEach(a => {
    a.addEventListener("pointerenter", () => say(about[a.dataset.abi])); a.addEventListener("focus", () => say(about[a.dataset.abi]));
    a.addEventListener("pointerleave", () => say(base)); a.addEventListener("blur", () => say(base));
  });
  if (/Android/i.test(navigator.userAgent)) $(`.apk[data-abi="${/arm64|aarch64/i.test(navigator.userAgent) ? "arm64-v8a" : "universal"}"]`).classList.add("is-yours");
  fetch("https://api.github.com/repos/kmab5/duplete/releases/latest").then(r => r.ok ? r.json() : null).then(release => {
    if (!release || !release.assets) return;
    $$(".apk").forEach(a => {
      const abi = a.dataset.abi, asset = release.assets.find(x => abi === "universal" ? x.name === `Duplete-${release.tag_name}.apk` : x.name.endsWith(`-${abi}.apk`));
      if (!asset) return;
      a.href = asset.browser_download_url;
      $(".apk-size", a).textContent = `${release.tag_name.slice(1)} · ${(asset.size / 1e6).toFixed(1)} MB`;
    });
  }).catch(() => {});
})();
