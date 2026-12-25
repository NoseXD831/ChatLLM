'use strict';
const $ = selector => document.querySelector(selector);
const dialog = $('dialog'), screenView = $('#screen'), full = $('#full');
const dots = $('#dots'), toggle = $('#toggle'), menu = $('#menu');
const reduced = matchMedia('(prefers-reduced-motion: reduce)');
const samples = [
  ['modelos', 'Modelos locales'], ['ajustes', 'Idioma de la aplicación'],
  ['chat', 'Nuevo chat'], ['hermes', 'Hermes Gateway']
].map(([name, title]) => ({src:'./assets/' + name + '.png', title, sample:true}));
let slides = samples, index = 0, timer, paused = reduced.matches, visible = true;
let renderId = 0;
const repo = 'NoseXD831/ChatLLM';
const folder = 'website/capturas';

function schedule() {
  clearTimeout(timer);
  toggle.setAttribute('aria-label', paused ? 'Reproducir animación' : 'Pausar animación');
  toggle.querySelector('use').setAttribute('href', paused ? '#play' : '#pause');
  if (!paused && visible && !document.hidden && !dialog.open && slides.length > 1) {
    timer = setTimeout(() => go(index + 1), 6500);
  }
}
function indicators() {
  dots.replaceChildren();
  slides.forEach(({title}, n) => {
    const dot = document.createElement('button');
    dot.setAttribute('aria-label', 'Mostrar ' + title);
    dot.onclick = () => go(n, true);
    dots.append(dot);
  });
  document.querySelectorAll('.pager,.back,.forward').forEach(el => el.hidden = slides.length < 2);
}
async function go(target, manual = false) {
  const id = ++renderId;
  clearTimeout(timer);
  const direction = target < index ? -1 : 1;
  if (manual) paused = true;
  index = (target + slides.length) % slides.length;
  const slide = slides[index];
  const img = new Image();
  img.alt = slide.title;
  img.src = slide.src;
  if (slide.sample) img.className = 'sample';
  try { await img.decode(); }
  catch {
    if (renderId !== id) return;
    slides = slides.filter(s => s !== slide);
    if (!slides.length && !slide.sample) slides = samples;
    if (!slides.length) return;
    indicators();
    return go(index % slides.length);
  }
  if (renderId !== id) return;
  const old = screenView.lastElementChild;
  const animate = old && old.src !== img.src && !reduced.matches && img.animate;
  screenView.replaceChildren(img);
  if (animate) {
    screenView.prepend(old);
    old.animate([{opacity:1}, {opacity:0, transform:'translateX(' + (-direction * 15) + '%)'}],
                {duration:390,fill:'forwards'}).onfinish = () => old.remove();
    img.animate([{opacity:0,transform:'translateX(' + direction * 17 + '%)'}, {opacity:1,transform:'none'}],
                {duration:480,easing:'ease-out'});
  }
  Array.from(dots.children).forEach((dot,n) => {
    dot.hidden = slides.length > 7 && Math.abs(n - Math.min(Math.max(index,3), slides.length-4)) > 3;
    dot.setAttribute('aria-current', String(index === n));
  });
  $('.device').setAttribute('aria-label','Ampliar captura de ' + slide.title);
  full.src = img.src;
  full.alt = img.alt;
  $('figcaption').textContent = slide.title + (slide.sample ? ' · Versión anterior' : '');
  if (slides.length > 1) new Image().src = slides[(index+1) % slides.length].src;
  schedule();
}

async function loadScreens() {
  // Only trust image filenames in the public folder. Never use arbitrary URLs from metadata.
  try {
    const response = await fetch('https://api.github.com/repos/' + repo + '/contents/' + folder + '?ref=main',
      {headers:{Accept:'application/vnd.github+json'},referrerPolicy:'no-referrer'});
    if (!response.ok) return;
    const files = await response.json();
    const images = files.filter(f => f.type === 'file' && f.size > 0 && f.size <= 10485760 &&
      /^[^./\\][^/\\]*\.(png|jpe?g|webp|avif)$/i.test(f.name))
      .sort((a,b) => a.name.localeCompare(b.name,'es',{numeric:true}))
      .map((f,i) => ({
        src:'https://raw.githubusercontent.com/' + repo + '/main/' + folder + '/' + encodeURIComponent(f.name) + '?v=' + encodeURIComponent(f.sha),
        title:f.name.replace(/\.[^.]+$/,'').replace(/^\d+[-_ ]*/, '').replace(/[-_]+/g,' ').trim() || 'Captura ' + (i+1)
      }));
    if (images.length && !dialog.open) { slides = images; indicators(); go(0); }
  } catch { /* Offline, API quota or an empty folder: keep the bundled screenshots. */ }
}
function openGallery() {
  dialog.showModal();
  schedule();
}
$('#show').onclick = $('.device').onclick = openGallery;
$('.close').onclick = () => dialog.close();
dialog.onclose = schedule;
dialog.onclick = e => { if (e.target === dialog) dialog.close(); };
document.querySelectorAll('.back,.forward').forEach(b => {
  b.onclick = () => go(index + (b.classList.contains('back') ? -1 : 1), true);
});
for (const element of [$('.device'),full]) {
  let start;
  element.addEventListener('touchstart', e => {start = e.touches[0]}, {passive:true});
  element.addEventListener('touchend', e => {
    if (!start) return;
    const dx = start.clientX-e.changedTouches[0].clientX, dy = start.clientY-e.changedTouches[0].clientY;
    if (Math.abs(dx) > 35 && Math.abs(dx) > Math.abs(dy)) {
      if (e.cancelable) e.preventDefault();
      go(index+Math.sign(dx),true);
    }
    start = null;
  }, {passive:false});
}
toggle.onclick = () => {paused = !paused; schedule()};
document.addEventListener('visibilitychange',schedule);
reduced.addEventListener('change', () => {paused = reduced.matches; schedule()});
new IntersectionObserver(([entry]) => {visible = entry.isIntersecting; schedule()}).observe($('.gallery'));
function setMenu(open) {
  $('#nav').classList.toggle('open',open);
  menu.setAttribute('aria-expanded',String(open));
}
menu.onclick = () => setMenu(!$('#nav').classList.contains('open'));
document.addEventListener('click', e => { if (!menu.contains(e.target)) setMenu(false) });
document.addEventListener('keydown', e => {
  if (e.key === 'Escape') setMenu(false);
  if (!dialog.open && !e.target.closest('.gallery')) return;
  if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
    e.preventDefault();
    go(index + (e.key === 'ArrowLeft' ? -1 : 1), true);
  }
});
$('#copy').onclick = async e => {
  const button = e.currentTarget;
  try {
    await navigator.clipboard.writeText($('#hash').textContent);
    button.textContent = 'Copiado';
  } catch {
    const r = new Range();
    r.selectNodeContents($('#hash'));
    getSelection().removeAllRanges();
    getSelection().addRange(r);
    button.textContent = 'Texto seleccionado para copiar';
  }
  setTimeout(() => button.textContent = 'Copiar SHA-256', 2500);
};
indicators();
go(0);
loadScreens();
