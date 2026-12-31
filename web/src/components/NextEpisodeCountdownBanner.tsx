import React, { useEffect, useState } from 'react';
import { Calendar, CheckCircle2, Clock } from 'lucide-react';
import { formatDetailsCountdown } from '../services/nextEpisode';
import type { NextEpisodeInfo } from '../types/ema';

interface Props {
  info: NextEpisodeInfo | null;
  lang: 'ar' | 'en';
}

export const NextEpisodeCountdownBanner: React.FC<Props> = ({ info, lang }) => {
  const [nowSec, setNowSec] = useState(() => Math.floor(Date.now() / 1000));

  useEffect(() => {
    if (!info) return;
    setNowSec(Math.floor(Date.now() / 1000));
    const current = Math.floor(Date.now() / 1000);
    const diff = info.airing_at_unix - current;
    const intervalMs = !info.date_only && diff > 0 && diff <= 3600 ? 1000 : 30_000;
    const timer = window.setInterval(() => {
      setNowSec(Math.floor(Date.now() / 1000));
    }, intervalMs);
    return () => window.clearInterval(timer);
  }, [info]);

  if (!info) return null;
  const display = formatDetailsCountdown(info, nowSec, lang);
  if (!display) return null;

  const Icon = display.justAired ? CheckCircle2 : display.isSeries ? Calendar : Clock;

  return (
    <div
      className="flex items-center gap-3 rounded-2xl px-4 py-3 border border-white/10 backdrop-blur-md"
      style={{ background: 'var(--bg-surface, #0E0E11)' }}
    >
      <Icon
        className={`w-[18px] h-[18px] shrink-0 ${
          display.justAired ? 'text-emerald-400' : 'text-[var(--accent-hover)]'
        }`}
      />
      <div className="min-w-0 flex-1">
        <div className="text-[13.5px] font-bold text-white leading-snug">{display.primary}</div>
        {display.subtext && (
          <div className="text-[11.5px] text-zinc-400 mt-0.5 truncate">{display.subtext}</div>
        )}
      </div>
    </div>
  );
};
