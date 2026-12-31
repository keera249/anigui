import React from 'react';
import ReactDOM from 'react-dom/client';
import App from './App';
import { installNativeShims } from './platform/adapter';
import { applyThemeToDom, type ThemeId } from './lib/theme';
import './styles/index.css';

installNativeShims();

// Zero white flash: apply stored theme immediately (Obsidian default)
const savedTheme = (localStorage.getItem('ema_theme_v1') || 'obsidian') as ThemeId;
applyThemeToDom(savedTheme);

if ('serviceWorker' in navigator && import.meta.env.PROD) {
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/sw.js').catch(() => undefined);
  });
}

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
);
