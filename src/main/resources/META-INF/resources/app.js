const $ = id => document.getElementById(id);
const SIDE = 64, TOP = 6, ROWS = 5, COLOURS = ['#ff5d73', '#ff9f45', '#ffd84d', '#5fe08a', '#4cc9ff', '#b18cff'];
const canvas = $('screen');
let socket, newest = null, past = [], paint = 1;
const send = text => { if (socket?.readyState === WebSocket.OPEN) socket.send(text); };
const hint = text => { if (text) $('hint').textContent = text; $('hint').className = text ? '' : 'gone'; };

// an old television
const gl = canvas.getContext('webgl2', {alpha: false, preserveDrawingBuffer: true});
const shader = (type, source) => { const s = gl.createShader(type); gl.shaderSource(s, source); gl.compileShader(s); if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s)); return s; };
const program = gl.createProgram();
gl.attachShader(program, shader(gl.VERTEX_SHADER, `#version 300 es
out vec2 at;
void main() { vec2 p = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.; at = vec2(p.x, 1. - p.y); gl_Position = vec4(p * 2. - 1., 0, 1); }`));
gl.attachShader(program, shader(gl.FRAGMENT_SHADER, `#version 300 es
precision highp float;
in vec2 at; out vec4 color; uniform sampler2D frame;
vec3 dot_(vec2 p) { vec2 i = floor(p - .5) + .5, f = p - i; f = smoothstep(.22, .78, f); return texture(frame, (i + f) / 64.).rgb; } // dots with soft corners
void main() {
  vec2 c = at - .5; vec2 uv = .5 + c * (1. + .10 * dot(c, c)); vec2 p = uv * 64.;
  vec3 sharp = dot_(p), glow = vec3(0);
  for (int i = 0; i < 20; i++) { float t = float(i) * 2.4, r = .8 + float(i) * .26; vec3 s = texture(frame, (p + r * vec2(cos(t), sin(t))) / 64.).rgb; glow += s * s; }
  color.rgb = sharp * (1. - .13 * pow(abs(sin(p.y * 3.14159)), 6.)) + glow / 20. * .5;
  vec2 edge = smoothstep(vec2(0), vec2(.012), uv) * smoothstep(vec2(0), vec2(.012), 1. - uv);
  color = vec4(color.rgb * edge.x * edge.y * (1. - .55 * dot(c, c)), 1);
}`));
gl.linkProgram(program); gl.useProgram(program);
gl.bindTexture(gl.TEXTURE_2D, gl.createTexture()); gl.pixelStorei(gl.UNPACK_ALIGNMENT, 1);
for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D, k, v);
new ResizeObserver(() => { const r = canvas.getBoundingClientRect(), d = Math.min(2, devicePixelRatio), side = Math.min(r.width, r.height); canvas.width = canvas.height = side * d; }).observe(canvas);

const small = [...document.querySelectorAll('.memory canvas')].map(c => c.getContext('2d')), image = new ImageData(SIDE, SIDE); image.data.fill(255);
function show(bytes) {
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGB, SIDE, SIDE, 0, gl.RGB, gl.UNSIGNED_BYTE, bytes);
  gl.viewport(0, 0, canvas.width, canvas.height); gl.drawArrays(gl.TRIANGLES, 0, 3);
  past.forEach((frame, k) => { for (let i = 0, j = 0; j < frame.length; i += 4) { image.data[i] = frame[j++]; image.data[i + 1] = frame[j++]; image.data[i + 2] = frame[j++]; } small[k + 4 - past.length].putImageData(image, 0, 0); });
}
const frame = () => { if (newest) { show(newest); newest = null; } requestAnimationFrame(frame); };
requestAnimationFrame(frame);

// the keys
const down = new Set(); let sent = 0;
const press = () => { const move = (down.has(1) ? 1 : 0) - (down.has(-1) ? 1 : 0); $('left').classList.toggle('down', move < 0); $('right').classList.toggle('down', move > 0); if (move !== sent) { sent = move; send(`key ${move}`); } };
const KEYS = {ArrowLeft: -1, ArrowRight: 1, a: -1, d: 1};
onkeydown = e => { if (e.key in KEYS) { e.preventDefault(); stopAuto(); hint(''); down.add(KEYS[e.key]); press(); } };
onkeyup = e => { if (e.key in KEYS) { down.delete(KEYS[e.key]); press(); } };
onblur = () => { if (!auto) { down.clear(); press(); } };
for (const [id, move] of [['left', -1], ['right', 1]]) { $(id).onpointerdown = e => { $(id).setPointerCapture(e.pointerId); stopAuto(); hint(''); down.add(move); press(); }; $(id).onpointerup = $(id).onpointercancel = () => { down.delete(move); press(); }; }

// plays by looking at the frame, as you do: white in the open is the ball, white at the bottom is the paddle
let auto = false, ball = null;
const middle = (bytes, from, to) => { let sum = 0, x = 0, y = 0; for (let i = from * SIDE; i < to * SIDE; i++) { const v = Math.max(0, Math.min(bytes[3 * i], bytes[3 * i + 1], bytes[3 * i + 2]) - 90); sum += v; x += v * (i % SIDE + .5); y += v * ((i / SIDE | 0) + .5); } return sum > 300 ? [x / sum, y / sum] : null; };
function play(bytes) {
  const now = middle(bytes, TOP + 4 * ROWS, 58), paddle = middle(bytes, 59, 61); if (!paddle) return;
  let to = 32; if (now) { to = now[0]; if (ball && now[1] > ball[1]) { to += (now[0] - ball[0]) / Math.max(.4, now[1] - ball[1]) * (58 - now[1]); to = Math.abs(to - 1.5) + 1.5; if (to > 62.5) to = 125 - to; } }
  ball = now; to += 3 * Math.sin(performance.now() / 900); // not always with the middle of the paddle
  down.clear(); if (to > paddle[0] + 1.5) down.add(1); if (to < paddle[0] - 1.5) down.add(-1); press();
}
const stopAuto = () => { if (auto) { auto = false; $('auto').ariaPressed = 'false'; down.clear(); press(); } };
$('auto').onclick = () => { if (auto) stopAuto(); else { auto = true; $('auto').ariaPressed = 'true'; hint(''); } };

// the bricks
[...COLOURS, null].forEach((colour, i) => { const b = document.createElement('button'); if (colour) b.style.background = colour; else { b.textContent = '✕'; b.className = 'none'; } b.title = colour ? 'paint a brick' : 'take a brick away'; b.ariaLabel = b.title; b.ariaPressed = String(i === 0); b.onclick = () => { paint = (i + 1) % 7; document.querySelectorAll('#paints button').forEach(o => { o.ariaPressed = String(o === b); }); }; $('paints').append(b); });
let last = '';
const lay = e => { const r = canvas.getBoundingClientRect(), side = Math.min(r.width, r.height), x = (e.clientX - r.left - (r.width - side) / 2) / side * SIDE, y = (e.clientY - r.top - (r.height - side) / 2) / side * SIDE, text = `paint ${Math.floor(x / 8)} ${Math.floor((y - TOP) / 4)} ${paint}`; if (x < 0 || x >= SIDE || y < TOP || y >= TOP + 4 * ROWS || text === last) return; last = text; send(text); };
canvas.onpointerdown = e => { canvas.setPointerCapture(e.pointerId); last = ''; hint(''); lay(e); canvas.onpointermove = lay; };
canvas.onpointerup = canvas.onpointercancel = () => { canvas.onpointermove = null; };

const toggle = (id, act) => { $(id).onclick = () => { const on = $(id).ariaPressed !== 'true'; $(id).ariaPressed = String(on); act(on); }; };
toggle('pause', on => send(`pause ${on ? 1 : 0}`));
$('begin').onclick = () => send('begin');

// how this start went; the GPU's part comes a little later
let started = false;
async function facts() {
  const server = await (await fetch('/api/server')).json(), s = ms => (ms / 1000).toFixed(2);
  started = server.gpuMillis > 0;
  $('server-facts').textContent = `Java ${server.java}, page after ${s(server.startMillis)} s, ${started ? `GPU after ${s(server.gpuMillis)} s` : 'GPU starting'}, ${server.aotCache ? 'with' : 'without'} Leyden AOT cache`;
  return server;
}

function connect() {
  socket = new WebSocket(`${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/dream`);
  socket.binaryType = 'arraybuffer';
  socket.onopen = async () => {
    const {version} = await facts();
    $('server').className = 'server'; $('server-name').textContent = `Quarkus ${version} is running`; sent = 0;
  };
  socket.onmessage = ({data}) => { newest = new Uint8Array(data); past = [...past.slice(-3), newest]; if (auto) play(newest); };
  socket.onclose = () => { $('server').className = 'server down'; $('server-name').textContent = 'Quarkus has stopped'; $('server-facts').textContent = 'waiting for it to come back'; $('speed').textContent = ''; setTimeout(connect, 1500); };
}
connect();
let ready = false;
setInterval(async () => {
  if (socket.readyState !== WebSocket.OPEN) return;
  try {
    if (!started) await facts();
    const s = await (await fetch('/api/status')).json();
    if (s.ready && !ready) { ready = true; hint('Hold ◀ or ▶ to move the paddle'); }
    if (s.problem) hint(`It cannot run here: ${s.problem}`);
    $('speed').textContent = s.ready && s.millis ? `frame ${s.frames.toLocaleString('en')}, imagined in ${s.millis.toFixed(1)} ms on the ${s.device}` : '';
  } catch { /* the socket tells when the server is gone */ }
}, 500);

const escape = s => s.replace(/[&<>]/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;'})[c]);
const highlight = text => escape(text).replace(
  /(\/\*[\s\S]*?\*\/|\/\/.*)|("[^"\n]*")|(@\w+)|\b(static|final|void|float|int|long|for|while|if|else|return|new|var|private|char|boolean|class|extends)\b|\b(\d[\w.]*)/g,
  (all, comment, string, annotation, keyword) => `<span class="${comment ? 'c' : string || annotation ? 'a' : keyword ? 'k' : 'n'}">${all}</span>`);
let code;
const select = tab => { document.querySelectorAll('[data-tab]').forEach(b => { b.ariaSelected = String(b.dataset.tab === tab); }); $('code').innerHTML = highlight(code[tab]); $('code').scrollTop = 0; };
document.querySelectorAll('[data-tab]').forEach(b => { b.onclick = () => select(b.dataset.tab); });
toggle('show', async on => { if (on) { code = await (await fetch('/api/code')).json(); select('dream'); } $('panel').hidden = !on; });
