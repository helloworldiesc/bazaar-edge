/* The coin wall: thousands of metal coins behind the page, each one really flipping.
 *
 * Every coin is a tiny spring simulated on the CPU (a few thousand additions a frame), and the whole wall is drawn by one
 * shader pass over one rectangle: each pixel works out which coin it is on and lights that coin's tilted face, rim and
 * emblem. No geometry, no textures to download, no blur passes. The glow between the coins is the coins' own colours read
 * back from a tiny mip-mapped texture.
 *
 * What a coin does is decided by the page: pictures (.stage elements) turn coins face up, text turns them away so it can be
 * read, the pointer brushes them like sequins, and waves roll through when something is clicked.
 */
(() => {
  'use strict';
  const canvas = document.getElementById('wall');
  const gl = canvas.getContext('webgl2', { alpha: false, antialias: false, depth: false, stencil: false, powerPreference: 'high-performance' });
  const still = matchMedia('(prefers-reduced-motion: reduce)');
  window.Wall = { wave() {}, look() {}, relayout() {}, scene() {}, ok: false };
  if (!gl) { document.documentElement.classList.add('flat'); return; }

  // ------------------------------------------------------------------ the shader

  const VERT = `#version 300 es
  void main(){ vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2); gl_Position = vec4(p * 2. - 1., 0., 1.); }`;

  const FRAG = `#version 300 es
  precision highp float;
  precision highp int;
  out vec4 o;
  uniform vec2 uRes;          // device pixels
  uniform float uPitch;       // device pixels between coins
  uniform float uTime;
  uniform vec3 uLight;        // pointer: x, y in device pixels, strength
  uniform ivec2 uGrid;
  uniform sampler2D uCoin;    // angle (16 bit), colour mix + palette, quiet
  uniform sampler2D uGlow;    // lit colour per coin, mip-mapped
  uniform vec3 uBg[2], uBack[2], uA[2], uB[2], uC[2];   // two looks at once, so a new one can roll across
  uniform float uDay[2];

  float hash(vec2 p){ p = fract(p * vec2(123.34, 456.21)); p += dot(p, p + 45.32); return fract(p.x * p.y); }

  // a dark studio: a wide soft box, a thin strip and a floor glow. Coins reflect this.
  float studio(vec3 r){
    float s = .07 + .12 * smoothstep(-1., 1., r.y);
    s += 1.7 * smoothstep(.62, .99, dot(r, normalize(vec3(-.42, .66, .62))));
    float strip = dot(r, normalize(vec3(.78, .12, .61)));
    s += 1.1 * smoothstep(.90, .985, strip);
    s += .5 * smoothstep(.7, 1., dot(r, normalize(vec3(.1, -.8, .58))));
    return s;
  }

  // the coin nearest to a point: rows are offset by half a coin
  void nearest(vec2 q, out ivec2 id, out vec2 d){
    float rowH = .8660254, best = 9.;
    float r0 = floor(q.y / rowH - .5);
    for (int k = 0; k < 2; k++){
      float row = r0 + float(k);
      float off = mod(row, 2.) * .5;
      float col = floor(q.x - off);
      vec2 c = vec2(col + off + .5, (row + .5) * rowH);
      vec2 v = q - c;
      float l = dot(v, v);
      if (l < best){ best = l; id = ivec2(int(col), int(row)); d = v; }
    }
  }

  void main(){
    vec2 px = vec2(gl_FragCoord.x, uRes.y - gl_FragCoord.y);
    vec2 q = px / uPitch + vec2(.5, .5);
    ivec2 id; vec2 d;
    nearest(q, id, d);
    ivec2 cid = clamp(id, ivec2(0), uGrid - 1);
    vec4 st = texelFetch(uCoin, cid, 0);
    float ang = (st.r * 255. * 256. + st.g * 255.) / 65535. * 6.2831853;
    int packed_ = int(st.b * 255. + .5);
    int pal = packed_ >> 7;
    float hue = float(packed_ & 127) / 127.;          // 0 accent, .5 gold, 1 bad
    float quiet = st.a;
    vec2 cellp = vec2(cid);

    vec3 bg = uBg[pal], back = uBack[pal];
    vec3 metal = hue < .5 ? mix(uA[pal], uB[pal], hue * 2.) : mix(uB[pal], uC[pal], hue * 2. - 1.);
    float day = uDay[pal];

    // the wall hangs like cloth: slow waves lean the coins, so light sweeps over them
    vec2 w = cellp * .055;
    float t = uTime;
    float lean = sin(w.x * 1.1 + w.y * .7 + t * .30) * .55 + sin(w.x * .6 - w.y * 1.5 - t * .22) * .42 + sin(w.x * 2.7 + w.y * 2.1 + t * .5) * .14;
    float lean2 = cos(w.x * 1.1 - w.y * 1.2 + t * .27) * .5 + sin(w.y * 2.1 + t * .41) * .25;
    float rnd = hash(cellp);
    float a = ang + lean * .25 + (rnd - .5) * .15;

    float ax = .42 + (rnd - .5) * .16;                 // the axis it flips about
    vec2 e1 = vec2(cos(ax), sin(ax)), e2 = vec2(-e1.y, e1.x);
    float ca = cos(a), sa = sin(a);
    float R = .455;
    vec2 uv = vec2(dot(d, e1), dot(d, e2)) / R;
    float aaw = 1.6 / (uPitch * R);

    float thick = .10;
    float face = sign(ca);
    float aca = max(abs(ca), .02);
    float half_ = sqrt(max(0., 1. - uv.x * uv.x));
    float vf = uv.y + sa * face * thick * .9;          // the near face sits slightly towards you
    float body = abs(uv.y) - (aca * half_ + abs(sa) * thick);
    float inBody = (1. - smoothstep(-aaw, aaw * .3, body)) * step(abs(uv.x), 1.);
    vec2 f = vec2(uv.x, vf / aca);
    float rho = length(f);
    float inFace = 1. - smoothstep(1. - aaw / aca * .8, 1. + aaw * .2, rho);

    // glow from the coins around, and the shadow under this one
    vec2 guv = (q - vec2(.5)) / vec2(float(uGrid.x), float(uGrid.y) * .8660254);
    vec3 g1 = textureLod(uGlow, guv, 1.6).rgb, g2 = textureLod(uGlow, guv, 3.2).rgb, g3 = textureLod(uGlow, guv, 4.8).rgb;
    vec3 glow = g1 * .30 + g2 * .30 + g3 * .16;
  glow *= glow * .55 + .45;
    vec2 sh = d / R - vec2(.12, .2);
    float shadow = smoothstep(1.35, .55, length(sh));
    vec3 col = bg * mix(1., .45 + .45 * day, shadow) + glow * (.62 - .42 * day) * (1. - quiet * .8);

    // the two faces
    vec3 n0 = vec3(sa * e2 * -face, ca * face);        // the normal turned towards us
    n0.y = -n0.y;
    vec2 rd = f / max(rho, 1e-3);
    float rim = smoothstep(.70, .80, rho) - smoothstep(.90, 1.02, rho) * 1.6;
    float groove = smoothstep(.62, .66, rho) - smoothstep(.66, .70, rho);
    vec2 bump2 = e1 * rd.x + e2 * rd.y * aca;
    vec3 n = normalize(n0 + vec3(bump2.x, -bump2.y, 0.) * (rim * .42 - groove * .5) + vec3(lean2 * .10, lean * .06, 0.));
    vec3 r = reflect(vec3(0., 0., -1.), n);
    vec2 toL = (uLight.xy - px) / uPitch;
    vec3 L = normalize(vec3(toL.x, -toL.y, 5.5));
    float fall = uLight.z / (1. + dot(toL, toL) * .012);
    float env = studio(r);
    float spec = pow(max(dot(r, L), 0.), 22.) * fall;

    // the emblem: the arrow from the logo, struck into the front
    vec2 ar = vec2(dot(f, vec2(e1.x, e2.x)), -dot(f, vec2(e1.y, e2.y)));
    float tip = max(abs(ar.x) * .78 + ar.y * .62 - .27, -ar.y - .02);
    float stem = max(abs(ar.x) - .14, abs(ar.y + .14) - .26);
    float arrow = 1. - smoothstep(-.03, .05, min(tip, stem));

    // metal: its darks go deep and saturated, its highlights burn towards white
    vec3 deep = metal * mix(metal, vec3(1.), .25);
    float hot = smoothstep(.75, 2.1, env);
    vec3 front = mix(deep * (.10 + env * .95), metal * (.2 + env * .80), smoothstep(.1, .9, env)) + mix(metal, vec3(1.), .6) * hot * 1.25;
    front = mix(front, metal * (.62 + env * .34), day * .75);
    front += metal * spec * 2.2 + vec3(spec * .6);
    front *= 1. - arrow * .6 - groove * .4;
    front += mix(metal, vec3(1.), .4) * (1. - smoothstep(.0, .09, abs(min(tip, stem) - .05))) * max(0., env - .35) * .5;
    front += metal * .05;
    vec3 enamel = back * (.10 + .50 * day + pow(env, 1.8) * (.80 - .36 * day)) + vec3(env * env * .010 * (1. - day)) + metal * spec * .16 + glow * .16 * (1. - quiet);
    enamel += back * rim * (.02 + env * env * .30) * (1. - quiet);
    enamel = mix(enamel, bg * (.92 + .08 * env), quiet * .86);
    front = mix(front, bg * 1.1 + metal * .05, quiet * .93);   // behind words even a flipping coin stays dim
    vec3 fc = face > 0. ? front : enamel;

    // the side, seen when it's nearly edge on: a bright milled edge
    float mill = .72 + .28 * sin(uv.x * 46.);
    vec3 side = metal * (.30 + 1.15 * pow(max(0., 1. - abs(uv.x)), .6)) * mill;
    side = mix(side, bg, quiet * .9);
    vec3 coin = mix(side, fc, inFace);
    col = mix(col, coin, inBody);

    // the edges of the wall fall away
    vec2 v = px / uRes - .5;
    col *= 1. - (.62 - .5 * day) * smoothstep(.12, .9, dot(v, v) * 1.75);
    // roll off the highlights, then a little grain so gradients don't band
    col = mix(col * 1.22 / (1. + col * .26), min(col, 1.), day);
    col += (hash(px + fract(uTime) * 91.) - .5) / 255. * 1.6;
    o = vec4(pow(max(col, 0.), vec3(1. / 2.2)), 1.);
  }`;

  function compile(type, src) {
    const s = gl.createShader(type);
    gl.shaderSource(s, src);
    gl.compileShader(s);
    return s;
  }
  const prog = gl.createProgram();
  gl.attachShader(prog, compile(gl.VERTEX_SHADER, VERT));
  const fs = compile(gl.FRAGMENT_SHADER, FRAG);
  gl.attachShader(prog, fs);
  gl.linkProgram(prog);
  const U = {}, aside = gl.getExtension('KHR_parallel_shader_compile');
  /** The graphics driver builds the shader in the background; asking for anything before it's done would freeze the page. */
  function whenBuilt(go) {
    if (aside && !gl.getProgramParameter(prog, aside.COMPLETION_STATUS_KHR) && !gl.isContextLost()) { setTimeout(() => whenBuilt(go), 30); return; }
    if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) { console.error(gl.getShaderInfoLog(fs) || gl.getProgramInfoLog(prog)); document.documentElement.classList.add('flat'); return; }
    gl.useProgram(prog);
    gl.bindVertexArray(gl.createVertexArray());
    for (let i = 0; i < gl.getProgramParameter(prog, gl.ACTIVE_UNIFORMS); i++) {
      const name = gl.getActiveUniform(prog, i).name.replace('[0]', '');
      U[name] = gl.getUniformLocation(prog, name);
    }
    gl.uniform1i(U.uCoin, 0);
    gl.uniform1i(U.uGlow, 1);
    go();
  }
  const tex = (unit, min, mag) => {
    const t = gl.createTexture();
    gl.activeTexture(gl.TEXTURE0 + unit);
    gl.bindTexture(gl.TEXTURE_2D, t);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, min);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, mag);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
    return t;
  };
  tex(0, gl.NEAREST, gl.NEAREST);
  tex(1, gl.LINEAR_MIPMAP_LINEAR, gl.LINEAR);
  gl.pixelStorei(gl.UNPACK_ALIGNMENT, 1);

  // ------------------------------------------------------------------ the coins

  let W = 0, H = 0, P = 16, cols = 0, rows = 0, N = 0;
  let X, Y, ang, vel, turns, pal, pend, quiet, pic, hueT, hue, brush, seed, coinTex, glowTex;
  // no graphics card behind this: draw far fewer pixels, less often
  const card = gl.getExtension('WEBGL_debug_renderer_info');
  const slowCard = /swiftshader|llvmpipe|basic render|software/i.test(card ? gl.getParameter(card.UNMASKED_RENDERER_WEBGL) : '');
  let scale = slowCard ? .45 : 1, dpr = 1;
  const ROW = 0.8660254, PI = Math.PI, TAU = PI * 2;

  function build() {
    W = innerWidth;
    H = innerHeight;
    P = W < 640 ? 11 : Math.max(13.5, Math.min(19, W / 94));
    P = Math.max(P, Math.sqrt(W * H / (13000 * ROW))); // at most about 13,000 coins, however big the screen
    cols = Math.ceil(W / P) + 2;
    rows = Math.ceil(H / (P * ROW)) + 2;
    N = cols * rows;
    const old = ang && { ang, pal, c: oc, n: on };
    X = new Float32Array(N); Y = new Float32Array(N); ang = new Float32Array(N).fill(PI); vel = new Float32Array(N); turns = new Float32Array(N);
    pal = new Uint8Array(N).fill(1); pend = new Uint8Array(N); quiet = new Float32Array(N); pic = new Float32Array(N); hueT = new Float32Array(N);
    hue = new Float32Array(N); brush = new Float32Array(N); seed = new Float32Array(N);
    coinTex = new Uint8Array(N * 4); glowTex = new Uint8Array(N * 4);
    for (let r = 0, i = 0; r < rows; r++) for (let c = 0; c < cols; c++, i++) {
      X[i] = (c + (r & 1) * .5 + .5 - .5) * P;
      Y[i] = ((r + .5) * ROW - .5) * P;
      const s = Math.sin(i * 127.1 + r * 311.7) * 43758.5453;
      seed[i] = s - Math.floor(s);
      if (old && c < old.c) { const j = r * old.c + c; if (j < old.n) ang[i] = ((old.ang[j] % TAU) + TAU) % TAU; }
    }
    oc = cols; on = N;
    if (game) gameSize(game);
    size();
    layout();
  }
  let oc = 0, on = 0;

  function size() {
    // a little more than the screen has, so thin edges stay smooth
    dpr = Math.min(Math.max(devicePixelRatio || 1, 1.7), 2, Math.sqrt(7e6 / (W * H))) * scale; // never more than 7 million pixels, even on 4K
    canvas.width = Math.max(1, Math.round(W * dpr));
    canvas.height = Math.max(1, Math.round(H * dpr));
    gl.viewport(0, 0, canvas.width, canvas.height);
    gl.uniform2f(U.uRes, canvas.width, canvas.height);
    gl.uniform1f(U.uPitch, P * dpr);
    gl.uniform2i(U.uGrid, cols, rows);
    // a hard edge to the glow's smallest mips keeps tiny windows valid
    gl.activeTexture(gl.TEXTURE0);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA8, cols, rows, 0, gl.RGBA, gl.UNSIGNED_BYTE, null);
    gl.activeTexture(gl.TEXTURE1);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.SRGB8_ALPHA8, cols, rows, 0, gl.RGBA, gl.UNSIGNED_BYTE, null);
  }

  // ------------------------------------------------------------------ what the page wants from the coins

  let lines = [];       // text, in page coordinates: one box per line, so coins hug the shape of the words
  const stages = [];    // where pictures go

  function layout() {
    lines = [];
    const sx = scrollX, sy = scrollY, range = document.createRange();
    for (const el of document.querySelectorAll('[data-quiet]')) {
      if (!el.offsetParent) continue;
      if (el.dataset.quiet === 'box') {
        const b = el.getBoundingClientRect();
        lines.push([b.left + sx, b.top + sy, b.right + sx, b.bottom + sy, 6]);
        continue;
      }
      for (const t of el.querySelectorAll('h1,h2,h3,p,dt,dd,li')) {
        if (!t.offsetParent) continue;
        range.selectNodeContents(t);
        for (const b of range.getClientRects()) if (b.width > 2) lines.push([b.left + sx, b.top + sy, b.right + sx, b.bottom + sy, 14]);
      }
      for (const t of el.querySelectorAll('.btn,.swatch,code')) {
        if (!t.offsetParent) continue;
        const b = t.getBoundingClientRect();
        lines.push([b.left + sx, b.top + sy, b.right + sx, b.bottom + sy, 8]);
      }
    }
    stages.length = 0;
    for (const el of document.querySelectorAll('.stage')) stages.push(el);
    dirty = true;
  }

  const SOFT = 64;
  function hush() {
    quiet.fill(0);
    if (game?.bare) return;
    const sy = scrollY, rh = P * ROW;
    for (let k = 0; k < lines.length; k++) {
      const L = lines[k], pad = L[4], x0 = L[0] - pad, x1 = L[2] + pad, y0 = L[1] - sy - pad * .6, y1 = L[3] - sy + pad * .6;
      if (y1 < -SOFT || y0 > H + SOFT) continue;
      const r0 = Math.max(0, Math.floor((y0 - SOFT) / rh)), r1 = Math.min(rows - 1, Math.ceil((y1 + SOFT) / rh) + 1);
      const c0 = Math.max(0, Math.floor((x0 - SOFT) / P) - 1), c1 = Math.min(cols - 1, Math.ceil((x1 + SOFT) / P) + 1);
      for (let r = r0; r <= r1; r++) for (let c = c0, i = r * cols + c0; c <= c1; c++, i++) {
        const dx = Math.max(x0 - X[i], 0, X[i] - x1), dy = Math.max(y0 - Y[i], 0, Y[i] - y1);
        let q = 1 - Math.sqrt(dx * dx + dy * dy) / SOFT;
        if (q <= 0) continue;
        q = q * q * (3 - 2 * q);
        if (q > quiet[i]) quiet[i] = q;
      }
    }
  }

  // ------------------------------------------------------------------ pictures, drawn small and read coin by coin

  const G = 96;
  const pad = document.createElement('canvas');
  const c2 = pad.getContext('2d', { willReadFrequently: true });
  const MINT = '#ff0000', GOLD = '#ffff00', BAD = '#ff00ff', DIM = '#700000';   // red: how far face up; green: gold; blue: bad
  const ease = (x) => { x = Math.max(0, Math.min(1, x)); return 1 - (1 - x) ** 3; };
  const born = new Map();

  function path(pts, upto) {
    let total = 0;
    for (let i = 1; i < pts.length; i++) total += Math.hypot(pts[i][0] - pts[i - 1][0], pts[i][1] - pts[i - 1][1]);
    let left = total * upto;
    c2.beginPath();
    c2.moveTo(pts[0][0], pts[0][1]);
    for (let i = 1; i < pts.length && left > 0; i++) {
      const l = Math.hypot(pts[i][0] - pts[i - 1][0], pts[i][1] - pts[i - 1][1]), k = Math.min(1, left / l);
      c2.lineTo(pts[i - 1][0] + (pts[i][0] - pts[i - 1][0]) * k, pts[i - 1][1] + (pts[i][1] - pts[i - 1][1]) * k);
      left -= l;
    }
    c2.stroke();
  }
  const disc = (x, y, r, f) => { c2.fillStyle = f; c2.beginPath(); c2.arc(x, y, r, 0, TAU); c2.fill(); };
  const star = (x, y, r, f, turn = 0) => {
    c2.fillStyle = f;
    c2.beginPath();
    for (let i = 0; i < 10; i++) { const a = -PI / 2 + turn + i * PI / 5, q = i & 1 ? r * .43 : r; c2.lineTo(x + Math.cos(a) * q, y + Math.sin(a) * q); }
    c2.closePath();
    c2.fill();
  };
  const round = (x, y, w, h, r, f) => { c2.fillStyle = f; c2.beginPath(); c2.roundRect(x, y, w, h, r); c2.fill(); };
  function coin(x, y, r, k = 1) {
    if (k <= 0) return;
    disc(x, y, r * k, GOLD);
    c2.strokeStyle = '#000';
    c2.lineWidth = r * .13;
    c2.beginPath(); c2.arc(x, y, r * .73 * k, 0, TAU); c2.stroke();
    c2.fillStyle = '#000';
    const s = r * k;
    c2.beginPath();
    c2.moveTo(x, y - s * .46); c2.lineTo(x + s * .42, y + s * .02); c2.lineTo(x + s * .16, y + s * .02); c2.lineTo(x + s * .16, y + s * .44);
    c2.lineTo(x - s * .16, y + s * .44); c2.lineTo(x - s * .16, y + s * .02); c2.lineTo(x - s * .42, y + s * .02);
    c2.closePath(); c2.fill();
  }

  // each gets seconds since it came into view; the canvas is G high and as wide as the stage asks
  const SCENES = {
    hero(t, w) {
      const k = ease(t / 1.9), cx = w * .74, cy = 25;
      const pts = [[w * .02, 86], [w * .16, 70], [w * .25, 75], [w * .38, 54], [w * .47, 60], [w * .60, 36], [cx, cy]];
      c2.save();
      c2.beginPath();
      c2.rect(0, 0, w * k, G);
      c2.clip();
      const gr = c2.createLinearGradient(0, 30, 0, 96);
      gr.addColorStop(0, '#840000'); gr.addColorStop(1, '#140000');
      c2.fillStyle = gr;
      c2.beginPath();
      c2.moveTo(pts[0][0], G);
      for (const p of pts) c2.lineTo(p[0], p[1]);
      c2.lineTo(cx, G);
      c2.fill();
      const fade = c2.createLinearGradient(cx - w * .24, 0, cx, 0);
      fade.addColorStop(0, 'rgba(0,0,0,0)'); fade.addColorStop(1, '#000');
      c2.fillStyle = fade;
      c2.fillRect(cx - w * .24, 0, w * .25, G);
      c2.restore();
      c2.lineJoin = c2.lineCap = 'round';
      c2.strokeStyle = MINT;
      c2.lineWidth = 8.5;
      path(pts, k);
      const pop = t < 1.5 ? 0 : 1 + Math.exp(-(t - 1.5) * 5) * Math.sin((t - 1.5) * 14) * .35 - Math.exp(-(t - 1.5) * 9);
      if (pop > 0) { disc(cx, cy, 25 * pop, '#000'); coin(cx, cy, 21.5, pop); }
    },
    looks(t, w) {
      for (let i = 0; i < 6; i++) { c2.strokeStyle = [MINT, GOLD][i & 1]; c2.lineWidth = 4.6; c2.beginPath(); const a = t * (.5 - i * .07) + i; c2.arc(w / 2, G / 2, 7 + i * 7.4, a, a + PI * 1.45); c2.lineCap = 'round'; c2.stroke(); }
    },
    plan(t, w) {
      const n = 7, bw = w / n * .62;
      for (let i = 0; i < n; i++) { const k = ease((t - i * .1) / .8), h = (84 - i * 10.5) * k * (1 + Math.sin(t * 1.3 + i) * .02); round((i + .5) * w / n - bw / 2, 92 - h, bw, h, 2.5, i < 2 ? GOLD : MINT); }
    },
    slot(t, w) {
      const s = 15, gap = 3.6, n = 4, x0 = (w - n * s - (n - 1) * gap) / 2, y0 = (G - n * s - (n - 1) * gap) / 2, hot = [5, 10, 3, 12][Math.floor(t / 1.3) % 4];
      for (let i = 0; i < 16; i++) { const x = x0 + (i % 4) * (s + gap), y = y0 + (i >> 2) * (s + gap); if (i === hot) { round(x - 2, y - 2, s + 4, s + 4, 3, GOLD); } else { c2.strokeStyle = '#a00000'; c2.lineWidth = 2.4; c2.strokeRect(x + 1.2, y + 1.2, s - 2.4, s - 2.4); } }
    },
    undercut(t, w) {
      c2.lineJoin = 'miter'; c2.lineCap = 'butt';
      const step = (y, d, col, k) => { c2.strokeStyle = col; c2.lineWidth = 6.5; const p = [[4, y]]; for (let i = 0; i < 4; i++) { const x = 4 + (w - 8) * (i + 1) / 4; p.push([x, p.at(-1)[1]], [x, p.at(-1)[1] + d]); } p.pop(); path(p, k); };
      const u = (t % 5.2);
      step(22, 9, BAD, ease(u / 1.2));
      step(46, 9, MINT, ease((u - .9) / 1.3));
      if (u > 2.4) { c2.fillStyle = GOLD; const y = 30 - ease((u - 2.4) / .6) * 18; c2.beginPath(); c2.moveTo(w - 22, y); c2.lineTo(w - 8, y + 16); c2.lineTo(w - 36, y + 16); c2.fill(); }
    },
    profit(t, w) {
      const v = (8.4 * ease(t / 1.6)).toFixed(1);
      c2.fillStyle = GOLD; c2.textAlign = 'center'; c2.textBaseline = 'middle';
      c2.font = '600 40px Montserrat, sans-serif';
      c2.font = `600 ${Math.min(40, 40 * w * .9 / c2.measureText('+8.4m').width)}px Montserrat, sans-serif`;
      c2.fillText(`+${v}m`, w / 2, 40);
      c2.strokeStyle = MINT; c2.lineWidth = 5.5; c2.lineCap = c2.lineJoin = 'round';
      path([[6, 88], [w * .22, 80], [w * .36, 83], [w * .55, 72], [w * .7, 75], [w - 6, 64]], ease(t / 1.6));
    },
    limit(t, w) {
      const k = .76 * ease(t / 1.6), a0 = PI * .75, R = 36;
      c2.lineCap = 'round'; c2.lineWidth = 11;
      c2.strokeStyle = DIM; c2.beginPath(); c2.arc(w / 2, 52, R, a0, a0 + PI * 1.5); c2.stroke();
      c2.strokeStyle = MINT; c2.beginPath(); c2.arc(w / 2, 52, R, a0, a0 + PI * 1.5 * Math.min(k, .5)); c2.stroke();
      if (k > .5) { c2.strokeStyle = GOLD; c2.lineCap = 'butt'; c2.beginPath(); c2.arc(w / 2, 52, R, a0 + PI * .75, a0 + PI * 1.5 * k); c2.stroke(); }
      c2.fillStyle = GOLD; c2.textAlign = 'center'; c2.textBaseline = 'middle'; c2.font = '600 24px Montserrat, sans-serif'; c2.fillText(String(Math.round(k * 100)), w / 2, 53);
    },
    live(t, w) {
      const at = [[.5, .5, 13], [.2, .26, 8], [.8, .28, 9], [.2, .76, 9], [.82, .74, 8], [.5, .12, 6], [.5, .9, 6]];
      c2.strokeStyle = DIM; c2.lineWidth = 2.6;
      for (let i = 1; i < at.length; i++) { c2.beginPath(); c2.moveTo(w * .5, 48); c2.lineTo(w * at[i][0], G * at[i][1]); c2.stroke(); const k = (t * .5 + i * .29) % 1; disc(w * (at[i][0] + (.5 - at[i][0]) * k), G * (at[i][1] + (.5 - at[i][1]) * k), 2.6, GOLD); }
      at.forEach((p, i) => disc(w * p[0], G * p[1], p[2] * ease((t - i * .1) / .5) * (1 + Math.sin(t * 2 + i * 1.7) * .06), i ? MINT : GOLD));
    },
    wins(t, w) {
      const b = [[.5, 58, GOLD, 0], [.22, 40, MINT, .15], [.78, 28, MINT, .3]];
      for (const [x, h, col, d] of b) { const k = ease((t - d) / .7); round(w * x - w * .125, 94 - h * k, w * .25, h * k, 2, col); }
      star(w * .5, 18, 14 * ease((t - .6) / .5), GOLD, Math.sin(t * .9) * .12);
    },
    shield(t, w) {
      const c = w / 2, k = ease(t / .9);
      c2.save(); c2.translate(c, 48); c2.scale(k, k);
      c2.fillStyle = MINT; c2.beginPath(); c2.moveTo(0, -42); c2.quadraticCurveTo(18, -30, 35, -30); c2.quadraticCurveTo(38, 18, 0, 42); c2.quadraticCurveTo(-38, 18, -35, -30); c2.quadraticCurveTo(-18, -30, 0, -42); c2.fill();
      c2.strokeStyle = '#000'; c2.lineWidth = 8; c2.lineJoin = c2.lineCap = 'round'; c2.beginPath(); c2.moveTo(-15, 1); c2.lineTo(-4, 13); c2.lineTo(17, -13); c2.stroke();
      c2.restore();
    },
    install(t, w) {
      const c = w / 2, y = Math.sin(t * 2.2) * 2.5;
      c2.fillStyle = GOLD; c2.fillRect(c - 7, 6 + y, 14, 38);
      c2.beginPath(); c2.moveTo(c - 23, 40 + y); c2.lineTo(c + 23, 40 + y); c2.lineTo(c, 66 + y); c2.fill();
      c2.strokeStyle = MINT; c2.lineWidth = 9; c2.lineJoin = c2.lineCap = 'round'; c2.beginPath(); c2.moveTo(c - 38, 66); c2.lineTo(c - 38, 88); c2.lineTo(c + 38, 88); c2.lineTo(c + 38, 66); c2.stroke();
    },
    star(t, w) { star(w / 2, 51, 44 * ease(t / .9) * (1 + Math.sin(t * 1.4) * .02), GOLD, Math.sin(t * .6) * .06); },
    talk(t, w) {
      const b = (x, y, ww, h, col, tail, k) => { if (k <= 0) return; c2.save(); c2.translate(x, y); c2.scale(k, k); round(-ww / 2, -h / 2, ww, h, 9, col); c2.fillStyle = col; c2.beginPath(); c2.moveTo(tail * ww * .28, h / 2 - 2); c2.lineTo(tail * ww * .44, h / 2 + 12); c2.lineTo(tail * ww * .06, h / 2 - 2); c2.fill(); for (let i = -1; i < 2; i++) disc(i * ww * .22, Math.sin(t * 3 - i) * 1.4, 3.6, '#000'); c2.restore(); };
      b(w * .4, 30, w * .62, 36, MINT, -1, ease(t / .6));
      b(w * .62, 66, w * .56, 32, GOLD, 1, ease((t - .5) / .6));
    },
    word(t, w) {
      c2.textAlign = 'center'; c2.textBaseline = 'middle';
      let s = 90;
      c2.font = `600 ${s}px Montserrat, sans-serif`;
      s = Math.min(92, s * (w * .94) / c2.measureText('FLIP').width);
      c2.font = `600 ${s}px Montserrat, sans-serif`;
      const gr = c2.createLinearGradient(0, 0, w, 0);
      const p = .5 + .5 * Math.sin(t * .5);
      gr.addColorStop(0, MINT); gr.addColorStop(Math.max(.02, Math.min(.98, p)), GOLD); gr.addColorStop(1, MINT);
      c2.fillStyle = gr;
      c2.fillText('FLIP', w / 2, 50);
    },
  };

  /** How wide each picture has to be to show whole, next to its height of 96. */
  const FIT = { hero: 104, plan: 84, slot: 84, undercut: 88, profit: 84, live: 90, wins: 80, shield: 84, install: 92, limit: 94, looks: 98, star: 94, talk: 92, word: 84 };

  let lastDraw = 0;
  const shots = new Map();   // stage -> { data, w }
  function pictures(now) {
    pic.fill(0);
    const fresh = now - lastDraw > 45;
    if (fresh) lastDraw = now;
    for (const el of stages) {
      const b = el.getBoundingClientRect();
      if (b.width < 8 || b.bottom < 0 || b.top > H) { born.delete(el); shots.delete(el); continue; }
      const name = el.dataset.scene;
      let life = born.get(el);
      if (!life || life.name !== name) {
        // wait until a good part of it is in view, so people see it being drawn
        if (Math.min(b.bottom, H) - Math.max(b.top, 0) < Math.min(b.height, H) * .22) continue;
        born.set(el, (life = { name, at: now }));
      }
      // the picture keeps its shape: in a box too narrow for it, the canvas grows taller instead of cutting the sides off
      const fit = FIT[name] ?? 96, m = name === 'hero' ? 0 : 3;
      let w = Math.min(320, Math.round((G + m * 2) * b.width / b.height) - m * 2), h = G;
      if (w < fit) { w = fit; h = Math.round((fit + m * 2) * b.height / b.width) - m * 2; }
      const cw = w + m * 2, ch = h + m * 2;
      let shot = shots.get(el);
      if (!shot || fresh || shot.name !== name) {
        pad.width = cw;
        pad.height = ch;
        c2.fillStyle = '#000';
        c2.fillRect(0, 0, cw, ch);
        c2.translate(m, m + Math.round((h - G) / 2));
        SCENES[name]?.(still.matches ? 99 : (now - life.at) / 1000, w);
        shot = { name, w: cw, h: ch, data: c2.getImageData(0, 0, cw, ch).data };
        shots.set(el, shot);
      }
      const rh = P * ROW, sx = shot.w / b.width, sy = shot.h / b.height, D = shot.data;
      const r0 = Math.max(0, Math.floor(b.top / rh)), r1 = Math.min(rows - 1, Math.ceil(b.bottom / rh) + 1);
      const c0 = Math.max(0, Math.floor(b.left / P) - 1), c1 = Math.min(cols - 1, Math.ceil(b.right / P) + 1);
      for (let r = r0; r <= r1; r++) for (let c = c0, i = r * cols + c0; c <= c1; c++, i++) {
        const u = (X[i] - b.left) * sx | 0, v = (Y[i] - b.top) * sy | 0;
        if (u < 0 || v < 0 || u >= shot.w || v >= shot.h) continue;
        const k = (v * shot.w + u) * 4, red = D[k];
        if (red < 8) continue;
        pic[i] = red / 255;
        hueT[i] = D[k + 2] > 127 ? 1 : D[k + 1] / Math.max(red, 1) * .5;
      }
    }
  }

  // ------------------------------------------------------------------ game of bazaar: Conway's game of life, in coins

  // Face up is alive. The rules are the real ones (2 or 3 neighbours: stays, exactly 3: a new coin), on the wall's rows and
  // columns, and the edges meet. New coins are the buy colour, old ones turn gold, and a coin that dies flashes red.
  let game = null;

  function gameSize(old) {
    const cell = new Uint8Array(N), age = new Uint16Array(N);
    if (old) for (let r = 0; r < Math.min(rows, old.rows); r++) for (let c = 0; c < Math.min(cols, old.cols); c++) { cell[r * cols + c] = old.cell[r * old.cols + c]; age[r * cols + c] = old.age[r * old.cols + c]; }
    Object.assign(game, { cell, age, next: new Uint8Array(N), cols, rows });
  }

  function gameStep() {
    const { cell, age, next } = game;
    let alive = 0;
    for (let r = 0; r < rows; r++) {
      const u = (r ? r - 1 : rows - 1) * cols, m = r * cols, d = (r < rows - 1 ? r + 1 : 0) * cols;
      for (let c = 0; c < cols; c++) {
        const a = c ? c - 1 : cols - 1, b = c < cols - 1 ? c + 1 : 0, i = m + c;
        const n = cell[u + a] + cell[u + c] + cell[u + b] + cell[m + a] + cell[m + b] + cell[d + a] + cell[d + c] + cell[d + b];
        const live = n === 3 || (n === 2 && cell[i]) ? 1 : 0;
        next[i] = live;
        alive += live;
        if (live) { if (cell[i]) age[i] = Math.min(999, age[i] + 1); else { age[i] = 0; hue[i] = 0; } }
        else if (cell[i]) { hueT[i] = 1; hue[i] = 1; }
      }
    }
    game.cell = next;
    game.next = cell;
    game.round++;
    game.alive = alive;
    // a market always has someone walking in: now and then a glider enters from an edge
    if (game.round % 45 === 0 && game.news) gameVisitor();
  }

  const GLIDER = [[0, 1], [1, 2], [2, 0], [2, 1], [2, 2]];
  function gameVisitor() {
    const r0 = Math.random() * rows | 0, c0 = Math.random() * cols | 0, fr = Math.random() < .5, fc = Math.random() < .5, side = Math.random() < .5;
    for (const [a, b] of GLIDER) {
      const r = ((side ? 0 : r0) + (fr ? 2 - a : a) + rows) % rows, c = ((side ? c0 : 0) + (fc ? 2 - b : b) + cols) % cols;
      game.cell[r * cols + c] = 1; game.age[r * cols + c] = 0;
    }
  }

  function gameShuffle() {
    // crowds with quiet streets between them, not an even mess
    const spots = Array.from({ length: Math.max(4, Math.round(N / 900)) }, () => [Math.random() * cols, Math.random() * rows, 5 + Math.random() * 9]);
    for (let r = 0, i = 0; r < rows; r++) for (let c = 0; c < cols; c++, i++) {
      let p = .03;
      for (const [x, y, s] of spots) if ((c - x) ** 2 + (r - y) ** 2 < s * s) { p = .36; break; }
      game.cell[i] = Math.random() < p ? 1 : 0;
      game.age[i] = 0;
    }
    game.round = 0;
    game.news = true;
    gameCount();
  }

  function gameCount() { game.alive = game.cell.reduce((a, b) => a + b, 0); game.said?.(game); }

  /** Puts coins down where the pointer is. */
  function gamePlant(x, y) {
    const r0 = Math.round((y / P + .5) / ROW - .5);
    for (let r = r0 - 1; r <= r0 + 1; r++) {
      if (r < 0 || r >= rows) continue;
      const c0 = Math.round(x / P - (r & 1) * .5);
      for (let c = c0 - 1; c <= c0 + 1; c++) {
        if (c < 0 || c >= cols) continue;
        const i = r * cols + c, dx = X[i] - x, dy = Y[i] - y;
        if (dx * dx + dy * dy > P * P * 1.1 || (r !== r0 || c !== c0) && Math.random() < .45) continue;
        game.cell[i] = 1; game.age[i] = 0;
      }
    }
    gameCount();
    kick();
  }

  function gamePaint(now) {
    if (!game.paused && now - game.at > (still.matches ? 650 : game.every)) { game.at = now; gameStep(); game.said?.(game); }
    if (!game.paused) busyUntil = now + 400;
    const { cell, age } = game;
    for (let i = 0; i < N; i++) {
      pic[i] = cell[i];
      if (cell[i]) hueT[i] = Math.min(.5, age[i] * .07);
    }
  }

  const life = {
    start(said) {
      if (game || !N) return;
      game = { round: 0, alive: 0, at: performance.now() + 700, every: 230, paused: false, news: true, bare: false, said };
      gameSize();
      // whatever the coins are showing comes alive, with a little of the market scattered around it
      for (let i = 0; i < N; i++) game.cell[i] = pic[i] > .5 || Math.random() < .13 ? 1 : 0;
      gameCount();
      kick();
    },
    stop() {
      if (!game) return;
      game = null;
      born.clear();
      shots.clear();
      dirty = true;
      wave(W / 2, H / 2, { speed: 1300, turn: 1, push: 10 });
      kick();
    },
    pause() { game.paused = !game.paused; kick(); return game.paused; },
    shuffle() { gameShuffle(); game.at = performance.now(); wave(W / 2, H / 2, { speed: 1600, turn: 0, push: 8 }); kick(); },
    clear() { game.cell.fill(0); game.age.fill(0); game.round = 0; game.news = false; gameCount(); kick(); },
    bare(on) { game.bare = on; dirty = true; kick(); },
    get on() { return !!game; },
    get board() { return game && { cell: game.cell, cols, rows }; }, // for testing
    step() { gameStep(); },
  };

  // ------------------------------------------------------------------ waves, the pointer, and the springs

  const waves = [];
  let px = -999, py = -999, pvx = 0, pvy = 0, pAt = 0, light = 0;

  /** A ring of flips from a point: `turn` full flips as it passes, or a nudge when it's 0; `gold` leaves coins face up a while. */
  function wave(x, y, { speed = 900, turn = 1, push = 9, reach = 1e4, gold = 0, repaint = false } = {}) {
    if (!N) return;
    if (still.matches) { if (repaint) pal.fill(1); kick(); return; }
    waves.push({ x, y, r: 0, speed, turn, push, reach, gold, repaint });
    kick();
  }

  function sim(dt) {
    const wl = waves.length, now = performance.now();
    for (let k = 0; k < wl; k++) {
      const v = waves[k], r0 = v.r, r1 = v.r + v.speed * dt;
      v.r = r1;
      const a = r0 * r0, b = r1 * r1, fade = Math.max(0, 1 - r0 / v.reach);
      for (let i = 0; i < N; i++) {
        const dx = X[i] - v.x, dy = Y[i] - v.y, d = dx * dx + dy * dy;
        if (d < a || d >= b) continue;
        vel[i] += v.push * fade * (.7 + seed[i] * .6);
        if (v.turn && fade > .02) turns[i] += v.turn * TAU;
        if (v.gold) brush[i] = Math.max(brush[i], v.gold * fade * (1 - quiet[i]));
        if (v.repaint) { pend[i] = 1; }
      }
    }
    for (let k = wl - 1; k >= 0; k--) { const v = waves[k]; if (v.r > v.reach || v.r > W + H + 200) { if (v.repaint) { for (let i = 0; i < N; i++) if (!pal[i]) pend[i] = 1; } waves.splice(k, 1); } }

    // brushing: coins under a moving pointer turn over and slowly turn back, like sequins
    const sp = Math.hypot(pvx, pvy), R = 64;
    if (!game && sp > 20 && now - pAt < 90) {
      const rh = P * ROW, r0 = Math.max(0, Math.floor((py - R) / rh)), r1 = Math.min(rows - 1, Math.ceil((py + R) / rh) + 1);
      const c0 = Math.max(0, Math.floor((px - R) / P) - 1), c1 = Math.min(cols - 1, Math.ceil((px + R) / P) + 1);
      for (let r = r0; r <= r1; r++) for (let c = c0, i = r * cols + c0; c <= c1; c++, i++) {
        const dx = X[i] - px, dy = Y[i] - py, f = 1 - (dx * dx + dy * dy) / (R * R);
        if (f <= 0) continue;
        brush[i] = Math.max(brush[i], Math.min(1, f * 1.7) * (1 - quiet[i]));
      }
    }
    pvx *= .86; pvy *= .86;
    light += ((now - pAt < 2500 ? 1 : 0) - light) * Math.min(1, dt * 3);

    // a market never sits still: now and then a coin trades
    if (!still.matches && !game) {
      let trades = dt * N * .0035 + Math.random();
      while (trades-- > 1) { const i = Math.random() * N | 0; if (quiet[i] < .2) { turns[i] += TAU; hueT[i] = Math.random() < .5 ? 0 : .5; } }
    }

    let moving = 0;
    const firm = game ? 3 : 1; // quicker flips, so each round is done before the next one
    const step = Math.min(dt, 1 / 40), damp = Math.exp(-(game ? 13 : 7.4) * step), bf = Math.exp(-dt * .62);
    for (let i = 0; i < N; i++) {
      brush[i] *= bf;
      const want0 = Math.max(pic[i], brush[i] * .98) * (1 - quiet[i]);
      const want = want0 > .82 ? 1 : want0 < .05 ? 0 : want0;
      if (brush[i] > .15 && brush[i] > pic[i]) hueT[i] += (.5 * (seed[i] > .4 ? 1 : 0) - hueT[i]) * .1;
      if (want === 0 && Math.abs(vel[i]) < .4) hueT[i] += (0 - hueT[i]) * .05; // resting coins show plain edges
      const target = PI * (1 - want) + turns[i];
      const e = target - ang[i];
      vel[i] += e * (52 + seed[i] * 44) * firm * step;
      vel[i] *= damp;
      ang[i] += vel[i] * step;
      hue[i] += (hueT[i] - hue[i]) * Math.min(1, dt * 7);
      if (pend[i] && Math.abs(Math.cos(ang[i])) < .34) { pal[i] = 1; pend[i] = 0; }
      if (Math.abs(e) > .02 || Math.abs(vel[i]) > .05) moving++;
    }
    return moving;
  }

  function snap() {
    for (let i = 0; i < N; i++) { const w = pic[i] * (1 - quiet[i]); ang[i] = PI * (1 - (w > .82 ? 1 : w < .05 ? 0 : w)); turns[i] = 0; vel[i] = 0; hue[i] = hueT[i]; pal[i] = 1; pend[i] = 0; }
  }

  function upload() {
    for (let i = 0, j = 0; i < N; i++, j += 4) {
      let a = ang[i] % TAU;
      if (a < 0) a += TAU;
      const v = a / TAU * 65535 | 0;
      coinTex[j] = v >> 8;
      coinTex[j + 1] = v & 255;
      coinTex[j + 2] = (pal[i] << 7) | (hue[i] * 127 | 0);
      coinTex[j + 3] = quiet[i] * 255 | 0;
      const lit = Math.cos(a), L = looks[pal[i]], k = lit > 0 ? lit * lit * (1 - quiet[i]) : 0;
      if (k > .01) {
        const h = hue[i], A = h < .5 ? L.a8 : L.b8, B = h < .5 ? L.b8 : L.c8, f = h < .5 ? h * 2 : h * 2 - 1;
        glowTex[j] = (A[0] + (B[0] - A[0]) * f) * k; glowTex[j + 1] = (A[1] + (B[1] - A[1]) * f) * k; glowTex[j + 2] = (A[2] + (B[2] - A[2]) * f) * k;
      } else glowTex[j] = glowTex[j + 1] = glowTex[j + 2] = 0;
      glowTex[j + 3] = 255;
    }
    gl.activeTexture(gl.TEXTURE0);
    gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, cols, rows, gl.RGBA, gl.UNSIGNED_BYTE, coinTex);
    gl.activeTexture(gl.TEXTURE1);
    gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, cols, rows, gl.RGBA, gl.UNSIGNED_BYTE, glowTex);
    gl.generateMipmap(gl.TEXTURE_2D);
  }

  // ------------------------------------------------------------------ looks

  const lin = (h) => [1, 3, 5].map((i) => (parseInt(h.slice(i, i + 2), 16) / 255) ** 2.2);
  const ints = (h) => [1, 3, 5].map((i) => parseInt(h.slice(i, i + 2), 16));
  function metals(l) {
    const day = l.day ? 1 : 0, bg = lin(l.bottom).map((v) => v * (day ? .97 : .85)), top = lin(l.top);
    return { bg, back: top.map((v, i) => (day ? v * .96 : v * 1.5 + lin(l.accent)[i] * .012 + .002)), a: lin(l.accent), b: lin(l.gold), c: lin(l.bad), day,
      a8: ints(l.accent), b8: ints(l.gold), c8: ints(l.bad) };
  }
  let looks = [null, null], started = false;
  function sendLooks() {
    const f = (k) => new Float32Array([...looks[0][k], ...looks[1][k]]);
    gl.uniform3fv(U.uBg, f('bg')); gl.uniform3fv(U.uBack, f('back')); gl.uniform3fv(U.uA, f('a')); gl.uniform3fv(U.uB, f('b')); gl.uniform3fv(U.uC, f('c'));
    gl.uniform1fv(U.uDay, new Float32Array([looks[0].day, looks[1].day]));
  }
  /** A new look rolls out from a point: every coin flips over and comes back in the new metal. */
  function look(l, x, y) {
    const m = metals(l);
    if (!N) { looks = [m, m]; return; } // not built yet
    if (!looks[1] || x === undefined) { looks = [m, m]; if (pal) pal.fill(1); }
    else { looks = [looks[1], m]; pal.fill(0); pend.fill(0); for (const w of waves) w.repaint = false; wave(x, y, { speed: 1250, turn: 1, push: 14, repaint: true }); }
    sendLooks();
    kick();
  }

  // ------------------------------------------------------------------ the loop

  const timer = gl.getExtension('EXT_disjoint_timer_query_webgl2');
  let query = null, asked = false, gpu = 0, frames = 0, cpu = 0;
  function readTimer() {
    if (!query || !asked || !gl.getQueryParameter(query, gl.QUERY_RESULT_AVAILABLE)) return;
    if (!gl.getParameter(timer.GPU_DISJOINT_EXT)) gpu = gpu * .7 + gl.getQueryParameter(query, gl.QUERY_RESULT) / 1e6 * .3;
    asked = false;
    // draw fewer pixels when the graphics card is struggling, and go back up when there's room
    if (gpu > 7 && scale > .45) { scale = Math.max(.45, scale - .15); gpu = 0; size(); }
    else if (gpu > 0 && gpu < 2.6 && scale < 1 && !slowCard) { scale = Math.min(1, scale + .1); gpu = 0; size(); }
  }
  let dirty = true, raf = 0, last = 0, busyUntil = 0, slow = 0, shownAt = 0;
  function kick() { busyUntil = performance.now() + 1200; if (!raf && !document.hidden) { last = performance.now(); raf = requestAnimationFrame(frame); } }

  function frame(now) {
    raf = 0;
    if (document.hidden || !looks[1] || !N) return; // N: not built yet
    // nothing happening: 30 frames a second is plenty for light drifting over metal
    const calm = now > busyUntil && now - pAt > 1500;
    if (!still.matches && now - shownAt < (slowCard ? (calm ? 140 : 45) : calm ? 30 : 0)) { raf = requestAnimationFrame(frame); return; }
    const c0 = performance.now();
    const dt = Math.min(.05, Math.max(.001, (now - last) / 1000));
    last = now;
    shownAt = now;
    if (dirty) { hush(); dirty = false; }
    if (game) gamePaint(now); else pictures(now);
    if (still.matches) snap();
    else if (sim(dt) > N * .01) busyUntil = Math.max(busyUntil, now + 200);
    upload();
    gl.uniform1f(U.uTime, still.matches ? 3 : now / 1000);
    gl.uniform3f(U.uLight, px * dpr, py * dpr, light);
    const time = timer && !asked && frames++ % 12 === 0;
    if (timer) readTimer();
    if (time) { query ??= gl.createQuery(); gl.beginQuery(timer.TIME_ELAPSED_EXT, query); }
    gl.drawArrays(gl.TRIANGLES, 0, 3);
    cpu = cpu * .9 + (performance.now() - c0) * .1;
    if (time) { gl.endQuery(timer.TIME_ELAPSED_EXT); asked = true; }
    // no timer (some phones and Safari): judge by long frames in a row instead
    if (!timer && !calm) {
      slow = dt > .024 ? slow + 1 : Math.max(0, slow - 1);
      if (slow > 40 && scale > .55) { scale = Math.max(.55, scale - .15); slow = 0; size(); }
    }
    if (!still.matches || game && !game.paused) raf = requestAnimationFrame(frame);
  }

  addEventListener('scroll', () => { dirty = true; kick(); }, { passive: true });
  let rt = 0;
  addEventListener('resize', () => { cancelAnimationFrame(rt); rt = requestAnimationFrame(() => { if (!started) return; if (innerWidth !== W || Math.abs(innerHeight - H) > 90) build(); else layout(); kick(); }); });
  addEventListener('pointermove', (e) => {
    const now = performance.now(), dt = Math.max(4, now - pAt);
    if (px > -900) { pvx = (e.clientX - px) / dt * 1000; pvy = (e.clientY - py) / dt * 1000; }
    px = e.clientX; py = e.clientY; pAt = now;
    if (game && e.buttons & 1 && !e.target.closest('a,button')) gamePlant(px, py);
    if (!still.matches) kick();
  }, { passive: true });
  addEventListener('pointerdown', (e) => { if (game && !e.target.closest('a,button')) gamePlant(e.clientX, e.clientY); else if (!e.target.closest('a,button')) wave(e.clientX, e.clientY, { speed: 760, turn: 1, push: 8, reach: 340 }); }, { passive: true });
  document.addEventListener('visibilitychange', () => { if (!document.hidden) kick(); });
  still.addEventListener('change', kick);
  canvas.addEventListener('webglcontextlost', (e) => { e.preventDefault(); cancelAnimationFrame(raf); canvas.hidden = true; });

  window.Wall = { ok: true, wave, look, life, relayout: () => { layout(); kick(); },
    stats: () => ({ gpu: +gpu.toFixed(2), cpu: +cpu.toFixed(2), coins: N, cols, rows, scale, dpr, quiet: quiet.reduce((a, b) => a + b, 0) | 0, up: pic.reduce((a, b) => a + (b > .5), 0) }),
    start() { whenBuilt(() => {
      build();
      sendLooks();
      started = true;
      document.fonts?.ready.then(() => { layout(); kick(); });
      new ResizeObserver(() => { layout(); kick(); }).observe(document.body);
      kick();
      wave(W * .06, H * .92, { speed: 1050, turn: 1, push: 12 }); // the whole wall turns over as the page opens
    }); },
    /** For testing: run one frame as if `ms` had passed. */
    tick(ms) { last = performance.now() - ms; frame(performance.now()); } };
})();
