import React from 'react';
import { AlertTriangle, CheckCircle2, Download, Loader2, X } from 'lucide-react';
import { platform } from '../platform/adapter';
import { useApp } from '../state/AppContext';

function formatMb(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 MB';
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export const WebDownloadTray: React.FC = () => {
  const { webDownloads, cancelWebDownload, dismissWebDownload, t } = useApp();
  if (webDownloads.length === 0) return null;

  return (
    <div className="fixed bottom-24 md:bottom-5 end-4 z-40 w-[min(22rem,calc(100vw-2rem))] space-y-2 pointer-events-none">
      {webDownloads.map((task) => {
        const isActive = task.phase === 'resolving' || task.phase === 'downloading' || task.phase === 'merging';
        return (
          <div
            key={task.id}
            className="pointer-events-auto glass-card rounded-2xl p-3.5 border border-white/15 shadow-2xl space-y-2"
          >
            <div className="flex items-start justify-between gap-2">
              <div className="flex items-center gap-2 min-w-0">
                {isActive ? (
                  <Loader2 className="w-4 h-4 text-white animate-spin shrink-0" />
                ) : task.phase === 'done' ? (
                  <CheckCircle2 className="w-4 h-4 text-emerald-400 shrink-0" />
                ) : (
                  <AlertTriangle className="w-4 h-4 text-red-400 shrink-0" />
                )}
                <div className="min-w-0">
                  <div className="text-xs font-bold text-white truncate">{task.title}</div>
                  <div className="text-[10px] text-zinc-400 truncate">
                    {task.phase === 'resolving'
                      ? t.resolvingStream
                      : task.phase === 'merging'
                        ? t.mergingFile
                        : task.phase === 'done'
                          ? t.downloadComplete
                          : task.phase === 'error'
                            ? task.error || t.downloadFailed
                            : `${t.downloading} • ${task.epNo}`}
                  </div>
                </div>
              </div>
              <button
                onClick={() => (isActive ? cancelWebDownload(task.id) : dismissWebDownload(task.id))}
                title={isActive ? t.cancel : t.close}
                className="p-1 rounded-lg text-zinc-400 hover:text-white hover:bg-white/10 shrink-0"
              >
                <X className="w-3.5 h-3.5" />
              </button>
            </div>

            {(isActive || task.phase === 'done') && (
              <div className="space-y-1">
                <div className="h-1.5 w-full rounded-full bg-white/10 overflow-hidden">
                  <div
                    className={`h-full transition-all duration-200 ${
                      task.phase === 'done' ? 'bg-emerald-400' : 'bg-[var(--accent)]'
                    }`}
                    style={{ width: `${Math.max(isActive ? 3 : 0, Math.min(100, task.percent))}%` }}
                  />
                </div>
                <div className="flex items-center justify-between text-[10px] text-zinc-400 font-mono">
                  <span className="flex items-center gap-1">
                    <Download className="w-3 h-3" />
                    {task.percent}%
                  </span>
                  <span>
                    {task.totalSegments > 1 ? `${task.completedSegments}/${task.totalSegments} • ` : ''}
                    {task.downloadedBytes > 0 ? formatMb(task.downloadedBytes) : ''}
                  </span>
                </div>
              </div>
            )}

            {platform.isIOS && task.iosLargeFileNotice && isActive && (
              <div className="text-[10px] text-amber-300/90 leading-snug bg-amber-500/10 border border-amber-400/20 rounded-lg px-2 py-1">
                {t.iosDownloadNotice}
              </div>
            )}
          </div>
        );
      })}
    </div>
  );
};
