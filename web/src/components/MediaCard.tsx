import React from 'react';
import { Star } from 'lucide-react';
import type { AnimeSearchResult } from '../types/ema';

interface MediaCardProps {
  item: AnimeSearchResult;
  onClick: (item: AnimeSearchResult) => void;
  subtitle?: string;
  progress?: number;
  compact?: boolean;
}

export const MediaCard: React.FC<MediaCardProps> = ({ item, onClick, subtitle, progress, compact }) => {
  const kindLabel = item.media_kind === 'Movie' ? 'MOVIE' : item.media_kind === 'Series' ? 'SERIES' : item.format || 'ANIME';
  return (
    <button
      onClick={() => onClick(item)}
      className={`group text-start flex flex-col shrink-0 transition-transform duration-200 active:scale-[0.97] ${
        compact ? 'w-[138px] sm:w-[158px]' : 'w-full'
      }`}
    >
      <div className="relative w-full aspect-[2/3] rounded-2xl overflow-hidden bg-[#0E0E11] border border-white/10 group-hover:border-white/30 transition-colors">
        {item.cover_url ? (
          <img
            src={item.cover_url}
            alt={item.title}
            loading="lazy"
            className="w-full h-full object-cover transition-transform duration-300 group-hover:scale-105"
          />
        ) : (
          <div className="w-full h-full flex items-center justify-center bg-zinc-900 text-zinc-600 text-xs p-3 text-center">
            {item.title}
          </div>
        )}
        <div className="absolute inset-x-0 bottom-0 h-20 bg-gradient-to-t from-black/90 via-black/30 to-transparent pointer-events-none" />
        {item.score ? (
          <div className="absolute top-2 end-2 px-1.5 py-0.5 rounded-md bg-black/75 backdrop-blur-md border border-white/15 flex items-center gap-1 text-[10px] font-semibold text-white">
            <Star className="w-2.5 h-2.5 fill-amber-400 text-amber-400" />
            <span>{(item.score / 10).toFixed(1)}</span>
          </div>
        ) : null}
        <div className="absolute bottom-2 start-2 px-1.5 py-0.5 rounded bg-black/70 backdrop-blur-sm border border-white/10 text-[9px] font-semibold tracking-wider text-zinc-300 uppercase">
          {kindLabel}
        </div>
        {typeof progress === 'number' && progress > 0 && (
          <div className="absolute inset-x-0 bottom-0 h-1 bg-white/15">
            <div className="h-full bg-[var(--progress)]" style={{ width: `${Math.min(100, Math.max(4, progress * 100))}%` }} />
          </div>
        )}
      </div>
      <div className="mt-2 px-0.5">
        <div className="text-xs sm:text-[13px] font-semibold text-zinc-100 line-clamp-1 group-hover:text-white">{item.title}</div>
        <div className="text-[11px] text-zinc-500 line-clamp-1 mt-0.5">
          {subtitle || [item.season_year, item.total_episodes ? `${item.total_episodes} EP` : null].filter(Boolean).join(' • ') || kindLabel}
        </div>
      </div>
    </button>
  );
};
