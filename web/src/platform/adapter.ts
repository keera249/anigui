export type DetectedOS = 'android' | 'windows' | 'linux' | 'ios' | 'macos' | 'other';

function detectOS(): DetectedOS {
  if (typeof navigator === 'undefined') return 'other';
  const ua = navigator.userAgent || '';
  const platformStr = (navigator.platform || '').toLowerCase();
  const maxTouch = navigator.maxTouchPoints || 0;

  if (/android/i.test(ua)) return 'android';
  if (/iphone|ipad|ipod/i.test(ua) || (platformStr.includes('mac') && maxTouch > 1)) return 'ios';
  if (/win/i.test(platformStr) || /windows/i.test(ua)) return 'windows';
  if (/mac/i.test(platformStr) || /macintosh/i.test(ua)) return 'macos';
  if (/linux/i.test(platformStr) || /linux/i.test(ua)) return 'linux';
  return 'other';
}

function detectStandalonePWA(): boolean {
  if (typeof window === 'undefined') return false;
  const nav = window.navigator as Navigator & { standalone?: boolean };
  const mqStandalone = window.matchMedia?.('(display-mode: standalone)')?.matches ?? false;
  const mqFullscreen = window.matchMedia?.('(display-mode: fullscreen)')?.matches ?? false;
  return Boolean(nav.standalone === true || mqStandalone || mqFullscreen);
}

function detectSafari(): boolean {
  if (typeof navigator === 'undefined') return false;
  const ua = navigator.userAgent || '';
  return /safari/i.test(ua) && !/chrome|chromium|crios|fxios|edgios|edg|opr|opera/i.test(ua);
}

const detectedOS = detectOS();
const isIOS = detectedOS === 'ios';
const isSafari = detectSafari();
const isStandalonePWA = detectStandalonePWA();

export const platform = {
  isWeb: true,
  isDesktop: false,
  isAndroid: false,
  isIOS,
  isSafari,
  isStandalonePWA,
  detectedOS,
  supportsOfflineDownloads: false,
  supportsWebFileDownload: true,
  supportsBatchDownloads: false,
  supportsSmartRollingDownloads: false,
  supportsAndroidWidgets: false,
  supportsDynamicAppIcon: false,
} as const;

export const API_BASE_URL = String(
  import.meta.env.VITE_API_BASE_URL || 'https://ani-gui-sync.anisuda.workers.dev',
).replace(/\/+$/, '');

export const GITHUB_REPO = 'keera249/anigui';
export const GITHUB_RELEASES_API = `https://api.github.com/repos/${GITHUB_REPO}/releases/latest`;
export const GITHUB_RELEASES_PAGE = `https://github.com/${GITHUB_REPO}/releases/latest`;

// Safe no-op IPC / native bridge guard so web never throws runtime errors
export function installNativeShims(): void {
  if (typeof window === 'undefined') return;
  const w = window as unknown as Record<string, unknown>;
  if (!w.electron) {
    const noop = async () => null;
    w.electron = new Proxy(
      {},
      {
        get: () => noop,
      },
    );
  }
}

export function buildProxyUrl(
  targetUrl: string,
  opts?: {
    referer?: string;
    origin?: string;
    ua?: string;
    vtt?: boolean;
    ep?: string;
    hls?: boolean;
    download?: boolean;
    filename?: string;
  },
): string {
  const params = new URLSearchParams();
  params.set('url', targetUrl);
  if (opts?.referer) params.set('referer', opts.referer);
  if (opts?.origin) params.set('origin', opts.origin);
  if (opts?.ua) params.set('ua', opts.ua);
  if (opts?.vtt) params.set('vtt', '1');
  if (opts?.ep) params.set('ep', opts.ep);
  if (opts?.hls) params.set('hls', '1');
  if (opts?.download) params.set('download', '1');
  if (opts?.filename) params.set('filename', opts.filename);
  return `${API_BASE_URL}/api/proxy?${params.toString()}`;
}
