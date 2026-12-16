const $ = id => document.getElementById(id);
const PROV = [
  {id: 'openrouter', name: 'OpenRouter', model: 'openrouter/auto', hint: 'Anahtar: openrouter.ai/keys. Yüzlerce model tek anahtarla.'},
  {id: 'gemini', name: 'Gemini', model: 'gemini-3.8-flash', hint: 'Anahtar: aistudio.google.com/apikey. Aynı anahtar Gemini sesi için de kullanılır.'},
  {id: 'deepseek', name: 'DeepSeek', model: 'deepseek-flash', hint: 'Anahtar: platform.deepseek.com. Ucuz ve hızlı; görüntü desteklemeyebilir.'},
  {id: 'openai', name: 'OpenAI', model: 'gpt-6-luna', hint: 'Anahtar: platform.openai.com/api-keys. Aynı anahtar OpenAI sesi için de kullanılır.'},
  {id: 'groq', name: 'Groq', model: 'llama-3.3-70b-versatile', hint: 'Anahtar: console.groq.com/keys. Çok hızlı cevap verir.'},
  {id: 'custom', name: 'Özel', model: '', hint: 'OpenAI uyumlu herhangi bir adres (https ile başlamalı). Yerel sunucuda anahtar boş olabilir.'}
];
const GEM = ['Kore', 'Puck', 'Zephyr', 'Charon', 'Fenrir', 'Leda', 'Orus', 'Aoede', 'Callirrhoe', 'Autonoe', 'Enceladus', 'Iapetus', 'Umbriel', 'Algieba', 'Despina', 'Erinome', 'Algenib', 'Rasalgethi', 'Laomedeia', 'Achernar', 'Alnilam', 'Schedar', 'Gacrux', 'Pulcherrima', 'Achird', 'Zubenelgenubi', 'Vindemiatrix', 'Sadachbia', 'Sadaltager', 'Sulafat'];
const OAI = ['marin', 'cedar', 'coral', 'alloy', 'ash', 'ballad', 'echo', 'fable', 'nova', 'onyx', 'sage', 'shimmer', 'verse'];
const HINTS = {
  system: 'Telefonun kendi sesi: ücretsiz ve çevrimdışı ama daha robotiktir.',
  gemini: 'Çok doğal ve duygulu bir insan sesi. Gemini anahtarı gerekir.',
  openai: 'Doğal, akıcı insan sesi. OpenAI anahtarı gerekir.',
  eleven: 'Çoğu zaman en gerçekçi ses. ElevenLabs anahtarı ve Voice ID gerekir.',
  off: 'Baretal konuşmaz, yalnızca yazar.'
};
const D = {
  provider: 'openrouter', fallback: '', providers: {},
  voice: {engine: 'system', talk: 'all', rate: 1, sysVoice: '', gemVoice: 'Kore', gemModel: '', oaiVoice: 'marin', oaiModel: '', elKey: '', elVoice: '', elModel: ''},
  autoStart: true, task: '', rules: '', temp: 0.2, steps: 60, delay: 800, loop: 3, scroll: 3, think: 'off',
  ask: true, human: true, deep: true, vision: false, autoVision: true, top: true, recent: []
};
const VK = Object.keys(D.voice);
const texts = ['task', 'rules', 'think'], nums = ['temp', 'steps', 'delay', 'loop', 'scroll'];
const checks = ['ask', 'human', 'deep', 'vision', 'autoVision', 'top', 'autoStart'];
let cfg = JSON.parse(JSON.stringify(D));
try {
  const s = JSON.parse(Android.load());
  cfg = Object.assign(cfg, s);
  cfg.voice = Object.assign({}, D.voice, s.voice || {});
  cfg.providers = s.providers || {};
} catch (e) {}
let editing = PROV.some(p => p.id === cfg.provider) ? cfg.provider : 'openrouter', listening = false, lastErr = '', heard = '', heardAt = 0;

function toast(m) {
  const t = $('toast');
  t.textContent = m;
  t.classList.add('on');
  clearTimeout(toast.h);
  toast.h = setTimeout(() => t.classList.remove('on'), 3200);
}
function dock(m) { $('say').textContent = m; }
function opts(sel, list, label) {
  sel.innerHTML = '';
  list.forEach(v => sel.add(new Option(label ? label(v) : v, v)));
}
function prov(id) {
  if (!cfg.providers[id]) cfg.providers[id] = {key: '', model: (PROV.find(p => p.id === id) || {}).model || '', url: ''};
  return cfg.providers[id];
}

/* ---------- sekmeler ---------- */
function tab(n) {
  document.querySelectorAll('section').forEach((s, i) => s.classList.toggle('show', i === n));
  document.querySelectorAll('#tabs button').forEach((b, i) => b.classList.toggle('on', i === n));
  if (n === 4) $('mem').value = Android.memory();
  window.scrollTo(0, 0);
}
document.querySelectorAll('#tabs button').forEach((b, i) => b.onclick = () => tab(i));

/* ---------- sağlayıcılar ---------- */
function readProv() {
  const p = prov(editing);
  p.key = $('p_key').value.replace(/\s/g, '');
  p.model = $('p_model').value.trim();
  p.url = $('p_url').value.trim();
}
function showProv() {
  const p = prov(editing), meta = PROV.find(x => x.id === editing);
  $('pname').textContent = meta.name;
  $('phint').textContent = meta.hint;
  $('p_key').value = p.key || '';
  $('p_model').value = p.model || '';
  $('p_url').value = p.url || '';
  $('pbadge').classList.toggle('on', cfg.provider === editing);
  $('mlist').hidden = true;
  $('tres').textContent = '';
  $('tres').className = '';
  document.querySelectorAll('#provs .pill').forEach(b => {
    b.classList.toggle('on', b.dataset.id === editing);
    b.classList.toggle('act', b.dataset.id === cfg.provider);
  });
}
function buildProvs() {
  $('provs').innerHTML = '';
  PROV.forEach(m => {
    const b = document.createElement('button');
    b.className = 'pill';
    b.dataset.id = m.id;
    b.textContent = m.name;
    b.onclick = () => { readProv(); editing = m.id; showProv(); };
    $('provs').appendChild(b);
  });
  opts($('fallback'), [''].concat(PROV.map(p => p.id)), v => v ? PROV.find(p => p.id === v).name : 'Yok');
  $('fallback').value = cfg.fallback || '';
}
$('eye').onclick = () => { $('p_key').type = $('p_key').type === 'password' ? 'text' : 'password'; };
$('mk').onclick = () => {
  readProv();
  const p = prov(editing);
  if (!p.model || (!p.key && editing !== 'custom')) { toast('Önce anahtar ve model adını yaz'); return; }
  cfg.provider = editing;
  save();
  showProv();
  toast(PROV.find(x => x.id === editing).name + ' aktif yapıldı');
};
$('tp').onclick = () => {
  readProv();
  save();
  $('tres').className = '';
  $('tres').textContent = 'Deneniyor…';
  Android.test(JSON.stringify(Object.assign({}, cfg, {provider: editing, fallback: ''})));
};
$('fm').onclick = () => {
  readProv();
  save();
  toast('Modeller getiriliyor…');
  Android.models(JSON.stringify(cfg), editing);
};
$('mlist').onchange = () => { if ($('mlist').value) $('p_model').value = $('mlist').value; };
window.onTest = (ok, msg) => {
  $('tres').className = ok ? 'good' : 'bad';
  $('tres').textContent = (ok ? '✅ ' : '❌ ') + msg;
};
window.onModels = (name, list, err) => {
  if (err) { toast('Liste alınamadı: ' + err); return; }
  if (name !== editing) return;
  opts($('mlist'), [''].concat(list), v => v || (list.length + ' model — birini seç'));
  $('mlist').hidden = false;
  toast(list.length + ' model bulundu');
};

/* ---------- ses ---------- */
function showEngine() {
  const e = $('v_engine').value;
  document.querySelectorAll('.eng').forEach(d => d.classList.toggle('show', d.dataset.e === e));
  $('vhint').textContent = HINTS[e] || '';
}
$('v_engine').onchange = showEngine;
$('v_rate').oninput = () => { $('rv').textContent = Number($('v_rate').value).toFixed(2) + 'x'; };
$('fv').onclick = () => { toast('Sesler aranıyor…'); Android.voices(); };
$('vlist').onchange = () => { if ($('vlist').value) $('v_sysVoice').value = $('vlist').value; };
window.onVoices = list => {
  if (!list.length) { toast('Türkçe ses bulunamadı'); return; }
  opts($('vlist'), [''].concat(list), v => v || (list.length + ' ses — birini seç'));
  $('vlist').hidden = false;
};
$('vt').onclick = () => {
  read();
  save();
  if (cfg.voice.engine === 'off') { toast('Ses kapalı'); return; }
  Android.voiceTest(JSON.stringify(cfg));
};

/* ---------- ayarlar ---------- */
function load() {
  texts.concat(nums).forEach(k => $(k).value = cfg[k]);
  checks.forEach(k => $(k).checked = !!cfg[k]);
  VK.forEach(k => { $('v_' + k).value = cfg.voice[k]; });
  $('rv').textContent = Number(cfg.voice.rate).toFixed(2) + 'x';
  showEngine();
  showProv();
}
function read() {
  readProv();
  texts.forEach(k => cfg[k] = $(k).value.trim());
  nums.forEach(k => cfg[k] = Number($(k).value));
  checks.forEach(k => cfg[k] = $(k).checked);
  VK.forEach(k => { const v = $('v_' + k).value; cfg.voice[k] = k === 'rate' ? Number(v) : v.trim(); });
  cfg.fallback = $('fallback').value;
  return JSON.stringify(cfg);
}
function save() { Android.save(read()); }
$('save').onclick = () => { save(); toast('Kaydedildi'); };
$('acc').onclick = () => Android.openAccess();
$('msave').onclick = () => { Android.setMemory($('mem').value); toast('Hafıza kaydedildi'); };
$('mclear').onclick = () => { if (confirm('Hafıza silinsin mi?')) { Android.setMemory(''); $('mem').value = ''; } };
$('copy').onclick = () => { Android.copy($('log').textContent); toast('Günlük kopyalandı'); };

/* ---------- görev ---------- */
['TikTok uygulamasını aç', 'ZArchiver uygulamasını aç', 'Ayarlar uygulamasını aç', 'Galeri uygulamasını aç'].forEach(t => {
  const c = document.createElement('button');
  c.className = 'pill';
  c.textContent = t;
  c.onclick = () => { $('task').value = t; };
  $('chips').appendChild(c);
});
function recent() {
  opts($('recent'), [''].concat(cfg.recent || []), v => v || 'Seç…');
}
$('recent').onchange = () => { if ($('recent').value) $('task').value = $('recent').value; };
function missing() {
  const p = cfg.providers[cfg.provider] || {};
  return (!p.model || (!p.key && cfg.provider !== 'custom')) ? 'Önce Model sekmesinde anahtar ve model gir' : '';
}
function go() {
  read();
  const m = missing();
  if (m) { toast(m); tab(1); return; }
  if (!cfg.task) { toast('Görevi yaz ya da mikrofona söyle'); return; }
  cfg.recent = [cfg.task].concat((cfg.recent || []).filter(t => t !== cfg.task)).slice(0, 10);
  recent();
  const e = Android.start(JSON.stringify(cfg));
  if (e) { toast(e); if (e.indexOf('ekran iznini') >= 0) tab(3); }
}
$('go').onclick = go;
$('pb').onclick = () => Android.pause();
$('sb').onclick = () => Android.stop();
$('ansbtn').onclick = answer;
function answer() {
  const a = $('ans').value.trim();
  if (!a) return;
  Android.reply(a);
  $('ans').value = '';
}

/* ---------- mikrofon ---------- */
function mic(mode) {
  if (listening) return;
  listening = true;
  setTimeout(() => { listening = false; }, 90000);
  heard = '';
  $('orb').className = 'orb listen';
  dock('Dinliyorum…');
  Android.listen(mode);
}
$('orb').onclick = () => mic('task');
$('ansmic').onclick = () => mic('answer');
window.onVoice = (text, mode, err) => {
  listening = false;
  $('orb').className = 'orb';
  text = (text || '').trim();
  if (!text) { dock(err || 'Seni duyamadım, tekrar dokunup söyler misin?'); return; }
  heard = text;
  heardAt = Date.now();
  const low = text.toLocaleLowerCase('tr');
  if (mode === 'answer') { $('ans').value = text; answer(); return; }
  if (/^(dur|durdur|iptal|vazgeç|bitir)(\s|$)/.test(low)) { Android.stop(); dock('Durduruldu'); return; }
  if (/^(sus|sessiz ol)(\s|$)/.test(low)) { Android.hush(); dock('Sustum'); return; }
  $('task').value = text.charAt(0).toLocaleUpperCase('tr') + text.slice(1);
  dock('“' + text + '”');
  tab(0);
  if (cfg.autoStart) go();
};

/* ---------- durum yoklama ---------- */
let busy = false;
setInterval(() => {
  let s;
  try { s = JSON.parse(Android.state()); } catch (e) { return; }
  const chip = $('st');
  const kind = !s.ready ? '' : s.paused ? 'pz' : s.running ? 'run' : 'ok';
  chip.className = 'chip ' + kind;
  chip.querySelector('b').textContent = !s.ready ? 'İzin gerekli' : s.paused ? 'Duraklatıldı' : s.running ? 'Çalışıyor' : 'Hazır';
  $('qbox').style.display = s.question ? 'block' : 'none';
  if ($('q').textContent !== s.question) $('q').textContent = s.question;
  $('fill').style.width = (s.max ? Math.min(100, s.step * 100 / s.max) : 0) + '%';
  $('stepinfo').textContent = s.running ? ('Adım ' + s.step + ' / ' + s.max) : '';
  $('orb').className = 'orb' + (listening ? ' listen' : s.running ? ' work' : s.speaking ? ' speak' : '');
  const lines = (s.log || '').split('\n').filter(x => x);
  if (!listening) {
    if (s.running) dock(lines.length ? lines[lines.length - 1].replace(/^\d\d:\d\d:\d\d\s*/, '') : 'Çalışıyorum…');
    else if (heard && Date.now() - heardAt < 6000) dock('“' + heard + '”');
    else dock(s.ready ? 'Mikrofona dokun ve söyle: “TikTok uygulamasını aç”' : 'Başlamak için Ayar sekmesinden ekran iznini aç');
  }
  const l = $('log');
  if (l.textContent !== s.log) { l.textContent = s.log; l.scrollTop = l.scrollHeight; }
  $('pb').title = s.paused ? 'Devam' : 'Duraklat';
  if (s.voiceErr !== lastErr) {
    lastErr = s.voiceErr || '';
    $('verr').className = lastErr ? 'bad' : '';
    $('verr').textContent = lastErr ? 'Ses uyarısı: ' + lastErr + ' (sistem sesine geçildi)' : '';
    if (lastErr) toast('Ses: ' + lastErr);
  }
}, 700);

/* ---------- başlangıç ---------- */
opts($('v_gemVoice'), GEM);
opts($('v_oaiVoice'), OAI);
buildProvs();
load();
recent();
document.addEventListener('focusin', e => {
  if (/INPUT|TEXTAREA|SELECT/.test(e.target.tagName) && e.target.type !== 'checkbox' && e.target.type !== 'range') document.body.classList.add('kb');
});
document.addEventListener('focusout', () => setTimeout(() => {
  const a = document.activeElement;
  if (!a || !/INPUT|TEXTAREA|SELECT/.test(a.tagName)) document.body.classList.remove('kb');
}, 150));
// BARETAL_SON
