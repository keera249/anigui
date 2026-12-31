export type ThemeId = 'obsidian' | 'crimson' | 'cyan' | 'purple' | 'gold' | 'emerald';

export interface ThemePalette {
  id: ThemeId;
  nameAr: string;
  nameEn: string;
  swatch: string;
  bgCanvas: string;
  bgSurface: string;
  bgElevated: string;
  glassBg: string;
  glassBorder: string;
  accent: string;
  accentHover: string;
  accentSoft: string;
  onAccent: string;
  watched: string;
  watchedBg: string;
  watchedBorder: string;
  progress: string;
}

export const THEMES: Record<ThemeId, ThemePalette> = {
  obsidian: {
    id: 'obsidian',
    nameAr: 'أسود أوبسيديان',
    nameEn: 'Obsidian Black',
    swatch: '#FFFFFF',
    bgCanvas: '#000000',
    bgSurface: '#0E0E11',
    bgElevated: '#16161B',
    glassBg: 'rgba(14, 14, 17, 0.78)',
    glassBorder: 'rgba(255, 255, 255, 0.09)',
    accent: '#FFFFFF',
    accentHover: '#E4E4E7',
    accentSoft: 'rgba(255, 255, 255, 0.10)',
    onAccent: '#09090B',
    watched: '#10B981',
    watchedBg: 'rgba(16, 185, 129, 0.12)',
    watchedBorder: 'rgba(16, 185, 129, 0.38)',
    progress: '#E4E4E7',
  },
  crimson: {
    id: 'crimson',
    nameAr: 'قرمزي',
    nameEn: 'Crimson',
    swatch: '#E50914',
    bgCanvas: '#000000',
    bgSurface: '#110C0D',
    bgElevated: '#1A1214',
    glassBg: 'rgba(17, 12, 13, 0.80)',
    glassBorder: 'rgba(255, 255, 255, 0.09)',
    accent: '#E50914',
    accentHover: '#FF3B45',
    accentSoft: 'rgba(229, 9, 20, 0.16)',
    onAccent: '#FFFFFF',
    watched: '#FB7185',
    watchedBg: 'rgba(229, 9, 20, 0.12)',
    watchedBorder: 'rgba(244, 63, 94, 0.40)',
    progress: '#FF3B45',
  },
  cyan: {
    id: 'cyan',
    nameAr: 'سماوي',
    nameEn: 'Cyan',
    swatch: '#00E5FF',
    bgCanvas: '#000000',
    bgSurface: '#0B1012',
    bgElevated: '#121A1D',
    glassBg: 'rgba(11, 16, 18, 0.80)',
    glassBorder: 'rgba(255, 255, 255, 0.09)',
    accent: '#00E5FF',
    accentHover: '#5CF2FF',
    accentSoft: 'rgba(0, 229, 255, 0.14)',
    onAccent: '#061318',
    watched: '#22D3EE',
    watchedBg: 'rgba(0, 229, 255, 0.12)',
    watchedBorder: 'rgba(0, 229, 255, 0.38)',
    progress: '#5CF2FF',
  },
  purple: {
    id: 'purple',
    nameAr: 'بنفسجي',
    nameEn: 'Purple',
    swatch: '#A855F7',
    bgCanvas: '#000000',
    bgSurface: '#0F0C13',
    bgElevated: '#181220',
    glassBg: 'rgba(15, 12, 19, 0.80)',
    glassBorder: 'rgba(255, 255, 255, 0.09)',
    accent: '#A855F7',
    accentHover: '#C084FC',
    accentSoft: 'rgba(168, 85, 247, 0.16)',
    onAccent: '#FFFFFF',
    watched: '#C084FC',
    watchedBg: 'rgba(168, 85, 247, 0.13)',
    watchedBorder: 'rgba(168, 85, 247, 0.42)',
    progress: '#D8B4FE',
  },
  gold: {
    id: 'gold',
    nameAr: 'ذهبي',
    nameEn: 'Gold',
    swatch: '#F59E0B',
    bgCanvas: '#000000',
    bgSurface: '#110F0B',
    bgElevated: '#1A1610',
    glassBg: 'rgba(17, 15, 11, 0.80)',
    glassBorder: 'rgba(255, 255, 255, 0.09)',
    accent: '#F59E0B',
    accentHover: '#FBBF24',
    accentSoft: 'rgba(245, 158, 11, 0.16)',
    onAccent: '#140D02',
    watched: '#FBBF24',
    watchedBg: 'rgba(245, 158, 11, 0.12)',
    watchedBorder: 'rgba(245, 158, 11, 0.40)',
    progress: '#FCD34D',
  },
  emerald: {
    id: 'emerald',
    nameAr: 'زمردي',
    nameEn: 'Emerald',
    swatch: '#10B981',
    bgCanvas: '#000000',
    bgSurface: '#0B100E',
    bgElevated: '#111A16',
    glassBg: 'rgba(11, 16, 14, 0.80)',
    glassBorder: 'rgba(255, 255, 255, 0.09)',
    accent: '#10B981',
    accentHover: '#34D399',
    accentSoft: 'rgba(16, 185, 129, 0.15)',
    onAccent: '#041A12',
    watched: '#34D399',
    watchedBg: 'rgba(16, 185, 129, 0.13)',
    watchedBorder: 'rgba(52, 211, 153, 0.42)',
    progress: '#6EE7B7',
  },
};

export const THEME_LIST: ThemePalette[] = [
  THEMES.obsidian,
  THEMES.crimson,
  THEMES.cyan,
  THEMES.purple,
  THEMES.gold,
  THEMES.emerald,
];

export function applyThemeToDom(themeId: ThemeId): void {
  const palette = THEMES[themeId] || THEMES.obsidian;
  const root = document.documentElement;
  root.style.setProperty('--bg-canvas', palette.bgCanvas);
  root.style.setProperty('--bg-surface', palette.bgSurface);
  root.style.setProperty('--bg-elevated', palette.bgElevated);
  root.style.setProperty('--glass-bg', palette.glassBg);
  root.style.setProperty('--glass-border', palette.glassBorder);
  root.style.setProperty('--accent', palette.accent);
  root.style.setProperty('--accent-hover', palette.accentHover);
  root.style.setProperty('--accent-soft', palette.accentSoft);
  root.style.setProperty('--on-accent', palette.onAccent);
  root.style.setProperty('--watched', palette.watched);
  root.style.setProperty('--watched-bg', palette.watchedBg);
  root.style.setProperty('--watched-border', palette.watchedBorder);
  root.style.setProperty('--progress', palette.progress);
  const meta = document.querySelector('meta[name="theme-color"]');
  if (meta) meta.setAttribute('content', palette.bgCanvas);
}
