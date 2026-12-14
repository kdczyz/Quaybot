const root = document.documentElement;
const header = document.querySelector('[data-header]');
const menuToggle = document.querySelector('[data-menu-toggle]');
const mobileMenu = document.querySelector('[data-mobile-menu]');
const themeToggle = document.querySelector('[data-theme-toggle]');
const screenToggle = document.querySelector('[data-screen-toggle]');
const heroShot = document.querySelector('#hero-shot');

const savedTheme = window.localStorage.getItem('quaybot-theme');
if (savedTheme === 'light') root.dataset.theme = 'light';

function setTheme(theme) {
  if (theme === 'light') root.dataset.theme = 'light';
  else delete root.dataset.theme;
  window.localStorage.setItem('quaybot-theme', theme);
}

themeToggle?.addEventListener('click', () => {
  setTheme(root.dataset.theme === 'light' ? 'dark' : 'light');
});

screenToggle?.addEventListener('click', () => {
  const light = root.dataset.theme === 'light';
  setTheme(light ? 'dark' : 'light');
  if (heroShot) heroShot.src = light ? '/assets/shot-dark.png' : '/assets/shot-light.png';
});

menuToggle?.addEventListener('click', () => {
  const isOpen = header.classList.toggle('menu-open');
  menuToggle.setAttribute('aria-expanded', String(isOpen));
});

mobileMenu?.querySelectorAll('a').forEach((link) => {
  link.addEventListener('click', () => {
    header.classList.remove('menu-open');
    menuToggle?.setAttribute('aria-expanded', 'false');
  });
});

document.querySelectorAll('a[href^="#"]').forEach((link) => {
  link.addEventListener('click', (event) => {
    const target = document.querySelector(link.getAttribute('href'));
    if (!target) return;
    event.preventDefault();
    target.scrollIntoView({ behavior: 'smooth', block: 'start' });
  });
});

const revealItems = document.querySelectorAll('.reveal');
if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
  revealItems.forEach((item) => item.classList.add('is-visible'));
} else {
  const revealObserver = new IntersectionObserver((entries, observer) => {
    entries.forEach((entry) => {
      if (!entry.isIntersecting) return;
      entry.target.classList.add('is-visible');
      observer.unobserve(entry.target);
    });
  }, { threshold: 0.12, rootMargin: '0px 0px -45px' });
  revealItems.forEach((item) => revealObserver.observe(item));
}

const wordReveal = document.querySelector('[data-word-reveal]');
if (wordReveal) {
  const source = wordReveal.innerHTML;
  wordReveal.innerHTML = source.replace(/(<br\s*\/?>)|([^<\s]+\s*)/g, (match, breakTag, word) => {
    if (breakTag) return breakTag;
    return `<span class="tagline-word">${word}</span>`;
  });
  const words = [...wordReveal.querySelectorAll('.tagline-word')];
  const lightAll = () => words.forEach((word) => word.classList.add('is-lit'));
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
    lightAll();
  } else {
    const wordObserver = new IntersectionObserver((entries, observer) => {
      entries.forEach((entry) => {
        if (!entry.isIntersecting) return;
        const index = words.indexOf(entry.target);
        window.setTimeout(() => entry.target.classList.add('is-lit'), Math.max(0, index) * 90);
        observer.unobserve(entry.target);
      });
    }, { threshold: 0.8, rootMargin: '0px 0px -18% 0px' });
    words.forEach((word) => wordObserver.observe(word));
  }
}

const demoFrame = document.querySelector('[data-demo-frame]');
const demoTitle = document.querySelector('[data-demo-title]');
const demoOpen = document.querySelector('[data-demo-open]');
const demoTabs = document.querySelectorAll('[data-demo]');

demoTabs.forEach((tab) => {
  tab.addEventListener('click', () => {
    const src = tab.dataset.demo;
    const title = tab.dataset.demoTitle || 'QuayBot 原始 UI 预览';
    demoTabs.forEach((item) => item.classList.toggle('is-active', item === tab));
    if (demoFrame) {
      demoFrame.style.opacity = '0.35';
      window.setTimeout(() => {
        demoFrame.src = src;
        demoFrame.addEventListener('load', () => { demoFrame.style.opacity = '1'; }, { once: true });
      }, 120);
    }
    if (demoTitle) demoTitle.textContent = title;
    if (demoOpen) demoOpen.href = src;
  });
});

const heroObserver = new IntersectionObserver((entries) => {
  const entry = entries[0];
  if (entry.isIntersecting) header.classList.remove('header-scrolled');
  else header.classList.add('header-scrolled');
}, { threshold: 0.1 });
const hero = document.querySelector('.hero');
if (hero) heroObserver.observe(hero);
