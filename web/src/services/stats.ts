import { findGenreLabel, type AppLang } from '../lib/i18n';
import { extractAnilistId } from './sync';
import type {
  AnimeSearchResult,
  FriendHistoryItem,
  GenreStat,
  HistoryEntry,
  LibraryState,
  MediaKind,
  MonthlyRecapStats,
  RecapMonthKey,
  WatchStats,
} from '../types/ema';

function inferKind(id: string, cat?: AnimeSearchResult): MediaKind {
  if (id.startsWith('mv_')) return 'Movie';
  if (id.startsWith('tv_')) return 'Series';
  return cat?.media_kind || 'Anime';
}

function isPlanToWatch(id: string, name: string): boolean {
  const i = id.trim().toLowerCase();
  const n = name.trim().toLowerCase();
  return (
    ['plan_to_watch', 'planning', 'ptw', 'planned', 'want_to_watch'].includes(i) ||
    n.includes('plan to watch') ||
    n.includes('سأشاهد') ||
    n.includes('أنوي مشاهد')
  );
}

export function computeWatchStats(library: LibraryState, history: HistoryEntry[]): WatchStats {
  const ptwIds = new Set<string>();
  const nonPtwIds = new Set<string>();
  const completedIds = new Set<string>();

  for (const list of library.status_lists) {
    const ptw = isPlanToWatch(list.id, list.name);
    const comp = list.id.toLowerCase() === 'completed';
    for (const raw of list.items) {
      const cid = extractAnilistId(raw);
      if (!cid) continue;
      if (ptw) ptwIds.add(cid);
      else {
        nonPtwIds.add(cid);
        if (comp) completedIds.add(cid);
      }
    }
  }

  const histById = new Map<string, HistoryEntry[]>();
  for (const h of history) {
    const cid = extractAnilistId(h.anilist_id);
    if (!cid || ptwIds.has(cid)) continue;
    const arr = histById.get(cid) || [];
    arr.push(h);
    histById.set(cid, arr);
  }

  const candidateIds = new Set<string>([...nonPtwIds, ...histById.keys()].filter((id) => !ptwIds.has(id)));
  let animeCount = 0;
  let seriesCount = 0;
  let moviesCount = 0;
  let totalMinutes = 0;
  let totalEpisodes = 0;
  const genreCounts = new Map<string, number>();

  for (const cid of candidateIds) {
    const cat = library.catalog[cid];
    const kind = inferKind(cid, cat);
    const entries = histById.get(cid) || [];
    const done = completedIds.has(cid);
    if (kind === 'Movie') {
      moviesCount += 1;
      if (done || entries.length > 0) {
        totalMinutes += 110;
        totalEpisodes += 1;
      }
    } else {
      if (kind === 'Series') seriesCount += 1;
      else animeCount += 1;
      const distinct = new Set(entries.map((e) => e.ep_no)).size;
      const eps = done ? Math.max(cat?.total_episodes || 0, distinct, 1) : distinct;
      totalEpisodes += eps;
      totalMinutes += eps * (kind === 'Series' ? 45 : 24);
    }
    for (const g of cat?.genres || []) {
      const key = g.trim().toLowerCase().replace(/[_-]/g, ' ');
      genreCounts.set(key, (genreCounts.get(key) || 0) + 1);
    }
  }

  const totalTitles = animeCount + seriesCount + moviesCount;
  const totalGenre = Array.from(genreCounts.values()).reduce((a, b) => a + b, 0);
  const topGenres: GenreStat[] = Array.from(genreCounts.entries())
    .sort((a, b) => b[1] - a[1])
    .slice(0, 4)
    .map(([key, count]) => ({
      key,
      label_ar: findGenreLabel(key, 'ar'),
      label_en: findGenreLabel(key, 'en'),
      count,
      percent: totalGenre > 0 ? Math.round((count * 100) / totalGenre) : 0,
    }));

  const completion = totalTitles > 0 ? Math.round((completedIds.size * 100) / totalTitles) : 0;
  const top = topGenres[0];
  const badge_ar = top ? `عاشق ${top.label_ar}` : 'مشاهد E-MA';
  const badge_en = top ? `${top.label_en} Connoisseur` : 'E-MA Viewer';

  return {
    total_hours: Math.round((totalMinutes / 60) * 10) / 10,
    total_episodes_watched: totalEpisodes,
    anime_count: animeCount,
    series_count: seriesCount,
    movies_count: moviesCount,
    top_genres: topGenres,
    completion_rate_percent: completion,
    badge_ar,
    badge_en,
  };
}

export function computeTasteMatch(
  myLib: LibraryState,
  myHist: HistoryEntry[],
  friendLib: LibraryState,
  friendHist: FriendHistoryItem[],
): { percent: number; sharedTitles: AnimeSearchResult[] } {
  const myIds = new Set<string>();
  const frIds = new Set<string>();
  for (const l of myLib.status_lists) if (!isPlanToWatch(l.id, l.name)) l.items.forEach((i) => myIds.add(extractAnilistId(i)));
  myHist.forEach((h) => myIds.add(extractAnilistId(h.anilist_id)));
  for (const l of friendLib.status_lists) if (!isPlanToWatch(l.id, l.name)) l.items.forEach((i) => frIds.add(extractAnilistId(i)));
  friendHist.forEach((h) => frIds.add(extractAnilistId(h.id)));

  const shared: AnimeSearchResult[] = [];
  for (const id of myIds) {
    if (frIds.has(id)) {
      const item = myLib.catalog[id] || friendLib.catalog[id];
      if (item) shared.push(item);
    }
  }
  const denom = Math.max(1, Math.min(myIds.size, frIds.size));
  const percent = myIds.size === 0 || frIds.size === 0 ? 0 : Math.min(100, Math.round((shared.length * 100) / denom));
  return { percent, sharedTitles: shared.slice(0, 12) };
}

export function availableRecapMonths(history: HistoryEntry[]): RecapMonthKey[] {
  const set = new Set<string>();
  const now = new Date();
  set.add(`${now.getUTCFullYear()}-${now.getUTCMonth() + 1}`);
  for (const h of history) {
    if (!h.timestamp) continue;
    const d = new Date(h.timestamp * 1000);
    set.add(`${d.getUTCFullYear()}-${d.getUTCMonth() + 1}`);
  }
  return Array.from(set)
    .map((k) => {
      const [y, m] = k.split('-').map(Number);
      return { year: y, month: m };
    })
    .sort((a, b) => b.year - a.year || b.month - a.month)
    .slice(0, 12);
}

export function computeMonthlyRecap(library: LibraryState, history: HistoryEntry[], target: RecapMonthKey): MonthlyRecapStats {
  const activeDays = new Set<number>();
  const dedup = new Map<string, { cid: string; title: string; kind: MediaKind; mins: number; done: boolean }>();

  for (const h of history) {
    if (!h.timestamp) continue;
    const d = new Date(h.timestamp * 1000);
    if (d.getUTCFullYear() !== target.year || d.getUTCMonth() + 1 !== target.month) continue;
    activeDays.add(Math.floor(h.timestamp / 86400));
    const cid = extractAnilistId(h.anilist_id);
    const cat = library.catalog[cid];
    const kind = inferKind(cid, cat);
    const mins = kind === 'Movie' ? 110 : kind === 'Series' ? 45 : 24;
    const key = `${cid}::${h.ep_no}`;
    if (!dedup.has(key)) {
      dedup.set(key, { cid, title: h.title || cat?.title || cid, kind, mins, done: true });
    }
  }

  let totalMinutes = 0;
  let completedEpisodes = 0;
  let completedMovies = 0;
  const byTitle = new Map<string, { cid: string; title: string; cover?: string | null; kind: MediaKind; eps: number; mins: number }>();
  const genreWeights = new Map<string, number>();

  for (const acc of dedup.values()) {
    totalMinutes += acc.mins;
    if (acc.kind === 'Movie') completedMovies += 1;
    else completedEpisodes += 1;
    const cat = library.catalog[acc.cid];
    const prev = byTitle.get(acc.cid) || { cid: acc.cid, title: acc.title, cover: cat?.cover_url, kind: acc.kind, eps: 0, mins: 0 };
    prev.eps += 1;
    prev.mins += acc.mins;
    byTitle.set(acc.cid, prev);
    for (const g of cat?.genres || []) {
      const k = g.trim().toLowerCase().replace(/[_-]/g, ' ');
      genreWeights.set(k, (genreWeights.get(k) || 0) + acc.mins);
    }
  }

  const topTitles = Array.from(byTitle.values())
    .sort((a, b) => b.mins - a.mins)
    .slice(0, 3)
    .map((t) => ({
      anilist_id: t.cid,
      title: t.title,
      cover_url: t.cover,
      media_kind: t.kind,
      episodes_count: t.eps,
      minutes_watched: Math.round(t.mins),
    }));

  const totalGw = Array.from(genreWeights.values()).reduce((a, b) => a + b, 0);
  const topGenreEntry = Array.from(genreWeights.entries()).sort((a, b) => b[1] - a[1])[0];
  const topGenre: GenreStat | null = topGenreEntry
    ? {
        key: topGenreEntry[0],
        label_ar: findGenreLabel(topGenreEntry[0], 'ar'),
        label_en: findGenreLabel(topGenreEntry[0], 'en'),
        count: Math.round(topGenreEntry[1]),
        percent: totalGw > 0 ? Math.round((topGenreEntry[1] * 100) / totalGw) : 100,
      }
    : null;

  const sortedDays = Array.from(activeDays).sort((a, b) => a - b);
  let longestStreak = 0;
  let cur = 0;
  let prevDay = -999;
  for (const day of sortedDays) {
    cur = day === prevDay + 1 ? cur + 1 : 1;
    if (cur > longestStreak) longestStreak = cur;
    prevDay = day;
  }

  return {
    month_key: target,
    total_minutes: Math.round(totalMinutes),
    completed_episodes: completedEpisodes,
    completed_movies: completedMovies,
    top_titles: topTitles,
    top_genre: topGenre,
    longest_streak_days: longestStreak,
    active_days: activeDays.size,
  };
}

export async function exportMonthlyRecapPng(recap: MonthlyRecapStats, profileName: string, lang: AppLang): Promise<void> {
  const w = 1080;
  const h = 1350;
  const canvas = document.createElement('canvas');
  canvas.width = w;
  canvas.height = h;
  const ctx = canvas.getContext('2d');
  if (!ctx) return;

  // Obsidian Black OLED backdrop
  ctx.fillStyle = '#000000';
  ctx.fillRect(0, 0, w, h);

  const glow = ctx.createRadialGradient(w / 2, 160, 40, w / 2, 160, 680);
  glow.addColorStop(0, 'rgba(255,255,255,0.12)');
  glow.addColorStop(1, 'rgba(0,0,0,0)');
  ctx.fillStyle = glow;
  ctx.fillRect(0, 0, w, h);

  ctx.strokeStyle = 'rgba(255,255,255,0.12)';
  ctx.lineWidth = 2;
  ctx.beginPath();
  ctx.roundRect(56, 56, w - 112, h - 112, 44);
  ctx.stroke();

  const monthLabel = `${recap.month_key.year}-${String(recap.month_key.month).padStart(2, '0')}`;
  ctx.fillStyle = '#A1A1AA';
  ctx.font = '600 28px Inter, sans-serif';
  ctx.textAlign = 'center';
  ctx.fillText(`E-MA WRAPPED  •  ${monthLabel}`, w / 2, 150);

  ctx.fillStyle = '#FFFFFF';
  ctx.font = '800 68px Inter, sans-serif';
  ctx.fillText(profileName || 'E-MA Viewer', w / 2, 236);

  const hours = (recap.total_minutes / 60).toFixed(1);
  ctx.fillStyle = '#FFFFFF';
  ctx.font = '800 132px Inter, sans-serif';
  ctx.fillText(`${hours}h`, w / 2, 415);

  ctx.fillStyle = '#A1A1AA';
  ctx.font = '500 30px "IBM Plex Sans Arabic", Inter, sans-serif';
  ctx.fillText(lang === 'ar' ? 'إجمالي ساعات المشاهدة' : 'Total Watch Time', w / 2, 468);

  // Metric Pills
  const metrics = [
    { v: String(recap.completed_episodes), l: lang === 'ar' ? 'حلقات' : 'Episodes' },
    { v: String(recap.completed_movies), l: lang === 'ar' ? 'أفلام' : 'Movies' },
    { v: `${recap.longest_streak_days}d`, l: lang === 'ar' ? 'أطول سلسلة' : 'Streak' },
  ];
  metrics.forEach((m, i) => {
    const bw = 290;
    const gap = 24;
    const x = (w - (bw * 3 + gap * 2)) / 2 + i * (bw + gap);
    ctx.fillStyle = 'rgba(20,20,24,0.92)';
    ctx.beginPath();
    ctx.roundRect(x, 535, bw, 160, 28);
    ctx.fill();
    ctx.strokeStyle = 'rgba(255,255,255,0.10)';
    ctx.stroke();

    ctx.fillStyle = '#FFFFFF';
    ctx.font = '700 54px Inter, sans-serif';
    ctx.fillText(m.v, x + bw / 2, 615);
    ctx.fillStyle = '#A1A1AA';
    ctx.font = '500 24px "IBM Plex Sans Arabic", Inter, sans-serif';
    ctx.fillText(m.l, x + bw / 2, 662);
  });

  if (recap.top_genre) {
    ctx.fillStyle = 'rgba(255,255,255,0.08)';
    ctx.beginPath();
    ctx.roundRect(140, 745, w - 280, 96, 24);
    ctx.fill();
    ctx.fillStyle = '#F4F4F5';
    ctx.font = '600 32px "IBM Plex Sans Arabic", Inter, sans-serif';
    const gLabel = lang === 'ar' ? recap.top_genre.label_ar : recap.top_genre.label_en;
    ctx.fillText(`${lang === 'ar' ? 'التصنيف المفضل:' : 'Top Genre:'} ${gLabel} (${recap.top_genre.percent}%)`, w / 2, 804);
  }

  ctx.textAlign = 'left';
  ctx.fillStyle = '#A1A1AA';
  ctx.font = '600 26px "IBM Plex Sans Arabic", Inter, sans-serif';
  ctx.fillText(lang === 'ar' ? 'الأكثر مشاهدة هذا الشهر' : 'Top Titles This Month', 110, 910);

  recap.top_titles.forEach((t, i) => {
    const y = 945 + i * 96;
    ctx.fillStyle = 'rgba(18,18,22,0.95)';
    ctx.beginPath();
    ctx.roundRect(96, y, w - 192, 78, 20);
    ctx.fill();
    ctx.fillStyle = '#FFFFFF';
    ctx.font = '700 28px Inter, sans-serif';
    ctx.textAlign = 'left';
    const clipped = t.title.length > 34 ? t.title.slice(0, 32) + '…' : t.title;
    ctx.fillText(`${i + 1}.  ${clipped}`, 128, y + 48);
    ctx.fillStyle = '#A1A1AA';
    ctx.textAlign = 'right';
    ctx.font = '500 24px Inter, sans-serif';
    ctx.fillText(`${t.minutes_watched}m`, w - 128, y + 47);
  });

  ctx.textAlign = 'center';
  ctx.fillStyle = '#71717A';
  ctx.font = '600 22px Inter, sans-serif';
  ctx.fillText('e-ma • Obsidian Black Streaming & Sync', w / 2, 1264);

  const link = document.createElement('a');
  link.download = `E-MA-Wrapped-${monthLabel}.png`;
  link.href = canvas.toDataURL('image/png');
  link.click();
}
