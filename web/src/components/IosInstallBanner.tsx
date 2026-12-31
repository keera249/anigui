import React, { useState } from 'react';
import { PlusSquare, Share, X } from 'lucide-react';
import { platform } from '../platform/adapter';
import { useApp } from '../state/AppContext';

const DISMISS_KEY = 'ema_ios_banner_dismissed_v1';

export const IosInstallBanner: React.FC = () => {
  const { t } = useApp();
  const [dismissed, setDismissed] = useState(() => localStorage.getItem(DISMISS_KEY) === '1');

  if (!platform.isIOS || !platform.isSafari || platform.isStandalonePWA || dismissed) {
    return null;
  }

  return (
    <div className="glass-card mx-4 mt-3 mb-1 rounded-2xl p-3.5 border border-white/15 flex items-start gap-3">
      <img src="/icons/apple-touch-icon.png" alt="E-MA" className="w-10 h-10 rounded-xl shrink-0 border border-white/10" />
      <div className="flex-1 min-w-0">
        <div className="text-sm font-semibold text-white">{t.iosGuideTitle}</div>
        <div className="text-xs text-zinc-400 mt-1 flex flex-wrap items-center gap-1.5">
          <Share className="w-3.5 h-3.5 text-zinc-200 inline" />
          <span>{t.iosStep1}</span>
          <span>→</span>
          <PlusSquare className="w-3.5 h-3.5 text-zinc-200 inline" />
          <span>{t.iosStep2}</span>
        </div>
      </div>
      <button
        onClick={() => {
          localStorage.setItem(DISMISS_KEY, '1');
          setDismissed(true);
        }}
        className="p-1.5 rounded-lg text-zinc-400 hover:text-white hover:bg-white/10 transition"
        aria-label={t.dismiss}
      >
        <X className="w-4 h-4" />
      </button>
    </div>
  );
};
