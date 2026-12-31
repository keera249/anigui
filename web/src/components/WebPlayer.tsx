import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import Hls from 'hls.js';
import {
  Camera,
  Check,
  Copy,
  Download,
  FastForward,
  Hand,
  Loader2,
  Maximize,
  Minimize,
  Moon,
  Pause,
  Play,
  SkipForward,
  Subtitles,
  Users,
  Volume2,
  VolumeX,
  X,
} from 'lucide-react';
import { buildProxyUrl, platform } from '../platform/adapter';
import {
  fetchAniSkipSegments,
  fetchSubdlOptions,
  isLikelyHlsUrl,
  loadSubtitleCues,
  parseSkipSegments,
  resolveStreamsForEpisode,
} from '../services/media';
import { extractAnilistId, sendWatchPartyInvite } from '../services/sync';
import {
  createWatchPartyRoom,
  DRIFT_TOLERANCE_SECS,
  joinWatchPartyRoom,
  leaveOrCleanupRoom,
  liveTargetPositionSec,
  sendRoomWaitPing,
  subscribeWatchPartyRoom,
  writeRoomAllowGuestsControl,
  writeRoomPlaybackState,
} from '../services/watchParty';
import { useApp } from '../state/AppContext';
import type {
  SkipSegment,
  StreamCandidate,
  SubtitleCue,
  SubtitleOption,
  WatchMode,
  WatchPartyMedia,
  WatchPartyRoomSnapshot,
} from '../types/ema';

function fmtTime(sec: number): string {
  if (!Number.isFinite(sec) || sec < 0) return '00:00';
  const s = Math.floor(sec);
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const r = s % 60;
  const p = (n: number) => String(n).padStart(2, '0');
  return h > 0 ? `${h}:${p(m)}:${p(r)}` : `${p(m)}:${p(r)}`;
}

export const WebPlayer: React.FC = () => {
  const {
    t,
    lang,
    playerTarget,
    openPlayer,
    history,
    recordPlaybackProgress,
    session,
    socialInbox,
    showToast,
    startWebDownload,
  } = useApp();

  const videoRef = useRef<HTMLVideoElement | null>(null);
  const containerRef = useRef<HTMLDivElement | null>(null);
  const hlsRef = useRef<Hls | null>(null);
  const audioCtxRef = useRef<AudioContext | null>(null);
  const sourceNodeRef = useRef<MediaElementAudioSourceNode | null>(null);
  const dryGainRef = useRef<GainNode | null>(null);
  const wetGainRef = useRef<GainNode | null>(null);
  const hideTimerRef = useRef<number | null>(null);
  const lastSaveRef = useRef<number>(0);
  const applyingRemoteRef = useRef(false);

  const [mode, setMode] = useState<WatchMode>(playerTarget?.mode || 'sub');
  const [episode, setEpisode] = useState<string>(playerTarget?.episode || '1');
  const [candidates, setCandidates] = useState<StreamCandidate[]>([]);
  const [selectedIdx, setSelectedIdx] = useState(0);
  const [loadingStream, setLoadingStream] = useState(true);
  const [streamError, setStreamError] = useState('');
  const [retryNonce, setRetryNonce] = useState(0);

  const [playing, setPlaying] = useState(false);
  const [currentTime, setCurrentTime] = useState(0);
  const [duration, setDuration] = useState(0);
  const [muted, setMuted] = useState(false);
  const [fullscreen, setFullscreen] = useState(false);
  const [showHud, setShowHud] = useState(true);

  const [skipSegments, setSkipSegments] = useState<SkipSegment[]>([]);
  const [subOptions, setSubOptions] = useState<SubtitleOption[]>([]);
  const [activeSubId, setActiveSubId] = useState<string>('off');
  const [subCues, setSubCues] = useState<SubtitleCue[]>([]);
  const [subOffset, setSubOffset] = useState(0);
  const [nightAudio, setNightAudio] = useState(false);
  const [activePanel, setActivePanel] = useState<'none' | 'subs' | 'sources' | 'party'>('none');

  // Watch Party State
  const [partyUid, setPartyUid] = useState<string>('');
  const [partyRoom, setPartyRoom] = useState<WatchPartyRoomSnapshot | null>(null);
  const [copiedCode, setCopiedCode] = useState(false);
  const [inviteOpen, setInviteOpen] = useState(false);
  const seenPingsRef = useRef<Record<string, number>>({});

  useEffect(() => {
    if (!playerTarget) return;
    setMode(playerTarget.mode);
    setEpisode(playerTarget.episode);
  }, [playerTarget]);

  const activeCandidate = candidates[selectedIdx] || null;
  const isHost = Boolean(partyRoom && partyUid && partyRoom.host_uid === partyUid);
  const canControl = !partyRoom || isHost || partyRoom.allow_guests_control;

  // Resume timestamp lookup
  const initialResumePos = useMemo(() => {
    if (!playerTarget) return 0;
    const cid = extractAnilistId(playerTarget.media.anilist_id || playerTarget.media.anime_id);
    const match = history.find((h) => extractAnilistId(h.anilist_id) === cid && h.ep_no === episode);
    if (!match?.resume) return 0;
    const frac = match.resume.duration_secs > 0 ? match.resume.pos_secs / match.resume.duration_secs : 0;
    return frac < 0.92 ? match.resume.pos_secs : 0;
  }, [playerTarget, history, episode]);

  // Resolve Streams + Skip Times + Subtitles
  useEffect(() => {
    if (!playerTarget) return;
    let active = true;
    setLoadingStream(true);
    setStreamError('');
    setCandidates([]);
    setSelectedIdx(0);
    setSubOptions([]);
    setSubCues([]);
    setActiveSubId('off');
    setSkipSegments([]);

    Promise.allSettled([
      resolveStreamsForEpisode(playerTarget.media, episode, mode),
      playerTarget.media.mal_id ? fetchAniSkipSegments(playerTarget.media.mal_id, episode) : Promise.resolve([]),
      fetchSubdlOptions(playerTarget.media, episode),
    ]).then(([streamsRes, skipRes, subdlRes]) => {
      if (!active) return;
      const list = streamsRes.status === 'fulfilled' ? streamsRes.value : [];
      if (list.length === 0) {
        setStreamError(lang === 'ar' ? 'تعذر العثور على رابط تشغيل لهذه الحلقة.' : 'No playable stream found for this episode.');
      } else {
        setCandidates(list);
        const miruroSkips = parseSkipSegments(list[0].skip_times);
        const apiSkips = skipRes.status === 'fulfilled' ? skipRes.value : [];
        setSkipSegments(miruroSkips.length > 0 ? miruroSkips : apiSkips);

        const opts: SubtitleOption[] = [];
        list.forEach((c, i) => {
          const sub = c.subtitle;
          if (sub.type === 'native_ar' && !opts.some((o) => o.url === sub.url)) {
            opts.push({
              id: `stream-ar-${i}`,
              label: `${c.server} — العربية`,
              lang: 'ar',
              url: sub.url,
              source: 'stream',
              referer: c.referer,
              origin: c.origin,
            });
          } else if (sub.type === 'en' && !opts.some((o) => o.url === sub.url)) {
            opts.push({
              id: `stream-en-${i}`,
              label: `${c.server} — English`,
              lang: 'en',
              url: sub.url,
              source: 'stream',
              referer: c.referer,
              origin: c.origin,
            });
          }
        });
        if (subdlRes.status === 'fulfilled') opts.push(...subdlRes.value);
        setSubOptions(opts);
        const autoAr = opts.find((o) => o.lang === 'ar') || opts[0];
        if (autoAr) setActiveSubId(autoAr.id);
      }
      setLoadingStream(false);
    });

    return () => {
      active = false;
    };
  }, [playerTarget, episode, mode, lang, retryNonce]);

  // Load Active Subtitle Cues
  useEffect(() => {
    if (activeSubId === 'off') {
      setSubCues([]);
      return;
    }
    const opt = subOptions.find((o) => o.id === activeSubId);
    if (!opt) return;
    let active = true;
    loadSubtitleCues(opt)
      .then((cues) => {
        if (active) setSubCues(cues);
      })
      .catch(() => {
        if (active) setSubCues([]);
      });
    return () => {
      active = false;
    };
  }, [activeSubId, subOptions]);

  // Attach HLS.js or Safari Native HLS
  useEffect(() => {
    const video = videoRef.current;
    if (!video || !activeCandidate) return;

    hlsRef.current?.destroy();
    hlsRef.current = null;
    setStreamError('');

    video.pause();
    video.removeAttribute('src');
    video.load();

    const isHls = activeCandidate.is_hls || isLikelyHlsUrl(activeCandidate.video_url);
    const proxiedUrl = buildProxyUrl(activeCandidate.video_url, {
      referer: activeCandidate.referer,
      origin: activeCandidate.origin,
      ua: activeCandidate.user_agent,
      hls: isHls,
    });

    const canNativeHls = Boolean(video.canPlayType('application/vnd.apple.mpegurl'));
    const useNativeHls = isHls && ((platform.isIOS && canNativeHls) || (!Hls.isSupported() && canNativeHls));
    let cancelled = false;
    let networkRetries = 0;
    let mediaRetries = 0;

    const failOrSwitchServer = (reason: string) => {
      if (cancelled) return;
      if (selectedIdx + 1 < candidates.length) {
        showToast(lang === 'ar' ? 'جاري التبديل لسيرفر آخر...' : 'Switching server...', 'default');
        setSelectedIdx((prev) => prev + 1);
      } else {
        setStreamError(
          reason ||
            (lang === 'ar'
              ? 'تعذر تشغيل جميع السيرفرات المتاحة لهذه الحلقة.'
              : 'All available servers failed for this episode.'),
        );
      }
    };

    const onLoadedMeta = () => {
      if (initialResumePos > 5 && video.duration > 30) {
        video.currentTime = Math.min(initialResumePos, video.duration - 5);
      }
      video.play().catch(() => undefined);
    };

    video.addEventListener('loadedmetadata', onLoadedMeta, { once: true });

    if (isHls && !useNativeHls && Hls.isSupported()) {
      const hls = new Hls({
        enableWorker: true,
        lowLatencyMode: false,
        maxBufferLength: 30,
        backBufferLength: 60,
        manifestLoadingMaxRetry: 3,
        levelLoadingMaxRetry: 3,
        fragLoadingMaxRetry: 4,
      });
      hlsRef.current = hls;
      hls.loadSource(proxiedUrl);
      hls.attachMedia(video);
      hls.on(Hls.Events.ERROR, (_ev, data) => {
        if (!data.fatal || cancelled) return;
        if (data.type === Hls.ErrorTypes.NETWORK_ERROR && networkRetries < 2) {
          networkRetries += 1;
          hls.startLoad();
          return;
        }
        if (data.type === Hls.ErrorTypes.MEDIA_ERROR && mediaRetries < 2) {
          mediaRetries += 1;
          hls.recoverMediaError();
          return;
        }
        failOrSwitchServer(
          lang === 'ar'
            ? 'تعذر تحميل البث من هذا المصدر. جرب سيرفر آخر أو أعد المحاولة.'
            : 'Stream failed to load from this source. Try another server or retry.',
        );
      });
    } else if (useNativeHls) {
      // iOS / macOS Safari native HLS
      video.src = proxiedUrl;
      video.load();
    } else {
      video.src = proxiedUrl;
      video.load();
    }

    return () => {
      cancelled = true;
      video.removeEventListener('loadedmetadata', onLoadedMeta);
      hlsRef.current?.destroy();
      hlsRef.current = null;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [activeCandidate]);

  // Night Audio Mode (Web Audio DynamicsCompressorNode with safe CORS fallback)
  const toggleNightAudio = useCallback(() => {
    const video = videoRef.current;
    if (!video) return;
    try {
      if (!audioCtxRef.current) {
        const Ctx = window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
        const ctx = new Ctx();
        const src = ctx.createMediaElementSource(video);
        const dry = ctx.createGain();
        const wet = ctx.createGain();
        const comp = ctx.createDynamicsCompressor();
        comp.threshold.value = -28;
        comp.knee.value = 30;
        comp.ratio.value = 10;
        comp.attack.value = 0.004;
        comp.release.value = 0.25;
        const makeup = ctx.createGain();
        makeup.gain.value = 2.0;

        dry.gain.value = 1;
        wet.gain.value = 0;

        src.connect(dry).connect(ctx.destination);
        src.connect(comp).connect(makeup).connect(wet).connect(ctx.destination);

        audioCtxRef.current = ctx;
        sourceNodeRef.current = src;
        dryGainRef.current = dry;
        wetGainRef.current = wet;
      }
      if (audioCtxRef.current.state === 'suspended') {
        void audioCtxRef.current.resume();
      }
      const next = !nightAudio;
      if (dryGainRef.current && wetGainRef.current) {
        dryGainRef.current.gain.value = next ? 0 : 1;
        wetGainRef.current.gain.value = next ? 1 : 0;
      }
      setNightAudio(next);
      showToast(next ? (lang === 'ar' ? 'تم تفعيل الوضع الليلي للصوت' : 'Night Audio Mode ON') : (lang === 'ar' ? 'تم إيقاف الوضع الليلي' : 'Night Audio Mode OFF'));
    } catch {
      showToast(lang === 'ar' ? 'الوضع الليلي غير متاح لهذا المصدر (CORS)' : 'Night Audio unavailable for this stream (CORS)', 'error');
    }
  }, [nightAudio, lang, showToast]);

  // Clean Frame Capture
  const handleFrameCapture = useCallback(() => {
    const video = videoRef.current;
    if (!video || video.videoWidth === 0) return;
    try {
      const canvas = document.createElement('canvas');
      canvas.width = video.videoWidth;
      canvas.height = video.videoHeight;
      const ctx = canvas.getContext('2d');
      if (!ctx) return;
      ctx.drawImage(video, 0, 0, canvas.width, canvas.height);
      const url = canvas.toDataURL('image/png');
      const link = document.createElement('a');
      link.download = `E-MA-${playerTarget?.media.title.replace(/\s+/g, '_') || 'frame'}-${episode}-${Math.floor(video.currentTime)}s.png`;
      link.href = url;
      link.click();
      showToast(lang === 'ar' ? 'تم حفظ اللقطة!' : 'Frame captured!', 'success');
    } catch {
      showToast(lang === 'ar' ? 'تعذر التقاط الإطار لهذا السيرفر' : 'Frame capture blocked by stream CORS', 'error');
    }
  }, [playerTarget, episode, lang, showToast]);

  // Watch Party: auto-join if launched from invite/code
  useEffect(() => {
    if (!playerTarget?.joinRoomId || partyRoom) return;
    const roomId = playerTarget.joinRoomId;
    joinWatchPartyRoom(roomId, session?.id || 'guest', session?.name || 'Guest', session?.avatar || null)
      .then(({ uid, snapshot }) => {
        setPartyUid(uid);
        setPartyRoom(snapshot);
        showToast(`${lang === 'ar' ? 'انضممت لغرفة' : 'Joined room'} ${snapshot.room_id}`, 'success');
      })
      .catch((err) => showToast(String(err?.message || err), 'error'));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [playerTarget?.joinRoomId]);

  // Watch Party SSE Subscription + Drift Sync
  useEffect(() => {
    if (!partyRoom?.room_id) return;
    const unsub = subscribeWatchPartyRoom(
      partyRoom.room_id,
      (snap) => {
        setPartyRoom(snap);
        // Check wait pings
        for (const ping of Object.values(snap.pings)) {
          if (ping.uid !== partyUid && seenPingsRef.current[ping.uid] !== ping.ts && ping.ts > 0) {
            seenPingsRef.current[ping.uid] = ping.ts;
            showToast(`${ping.name}: ${ping.message}`, 'default');
          }
        }
        // Apply playback state if not the one writing
        const video = videoRef.current;
        if (!video) return;
        const targetPos = liveTargetPositionSec(snap.state);
        const drift = Math.abs(video.currentTime - targetPos);
        applyingRemoteRef.current = true;
        if (drift > DRIFT_TOLERANCE_SECS) {
          video.currentTime = targetPos;
        }
        if (snap.state.is_playing && video.paused) {
          video.play().catch(() => undefined);
        } else if (!snap.state.is_playing && !video.paused) {
          video.pause();
        }
        window.setTimeout(() => {
          applyingRemoteRef.current = false;
        }, 450);
      },
      () => {
        showToast(lang === 'ar' ? 'تم إغلاق غرفة المشاهدة.' : 'Watch Party ended.');
        setPartyRoom(null);
      },
    );
    return unsub;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [partyRoom?.room_id]);

  const handleStartParty = async () => {
    if (!playerTarget) return;
    const video = videoRef.current;
    const media: WatchPartyMedia = {
      media_id: playerTarget.media.anime_id || playerTarget.media.anilist_id,
      media_type: playerTarget.media.media_kind === 'Movie' ? 'movie' : playerTarget.media.media_kind === 'Series' ? 'series' : 'anime',
      title: playerTarget.media.title,
      episode_label: episode,
      episode_number: Number(episode.match(/\d+$/)?.[0] || 1),
      source_id: activeCandidate ? `${mode}|${activeCandidate.server}|${activeCandidate.quality}` : `${mode}||best`,
      poster_url: playerTarget.media.cover_url || '',
    };
    try {
      const { uid, snapshot } = await createWatchPartyRoom(
        session?.id || 'guest',
        session?.name || 'Host',
        session?.avatar || null,
        media,
        Boolean(video && !video.paused),
        video?.currentTime || 0,
      );
      setPartyUid(uid);
      setPartyRoom(snapshot);
      showToast(`${t.roomCode}: ${snapshot.room_id}`, 'success');
    } catch (err) {
      showToast(String((err as Error)?.message || err), 'error');
    }
  };

  const handleLeaveParty = async () => {
    if (!partyRoom) return;
    const room = partyRoom;
    setPartyRoom(null);
    try {
      await leaveOrCleanupRoom(room.room_id, partyUid, room.host_uid === partyUid);
    } catch {
      // ignore
    }
  };

  const togglePlay = () => {
    const video = videoRef.current;
    if (!video || !canControl) return;
    if (video.paused) {
      void video.play();
      if (partyRoom) void writeRoomPlaybackState(partyRoom.room_id, true, video.currentTime);
    } else {
      video.pause();
      if (partyRoom) void writeRoomPlaybackState(partyRoom.room_id, false, video.currentTime);
    }
  };

  const handleSeek = (nextTime: number) => {
    const video = videoRef.current;
    if (!video || !canControl) return;
    video.currentTime = nextTime;
    setCurrentTime(nextTime);
    if (partyRoom) void writeRoomPlaybackState(partyRoom.room_id, !video.paused, nextTime);
  };

  const toggleFullscreen = async () => {
    if (!document.fullscreenElement) {
      await containerRef.current?.requestFullscreen?.().catch(() => undefined);
      setFullscreen(true);
    } else {
      await document.exitFullscreen?.().catch(() => undefined);
      setFullscreen(false);
    }
  };

  const bumpHud = () => {
    setShowHud(true);
    if (hideTimerRef.current) window.clearTimeout(hideTimerRef.current);
    hideTimerRef.current = window.setTimeout(() => {
      if (playing && activePanel === 'none') setShowHud(false);
    }, 3500);
  };

  // Active subtitle cue
  const activeCueText = useMemo(() => {
    if (subCues.length === 0) return '';
    const adj = currentTime - subOffset;
    return subCues
      .filter((c) => adj >= c.start && adj <= c.end)
      .map((c) => c.text)
      .join('\n');
  }, [subCues, currentTime, subOffset]);

  // Active Skip Intro/Outro segment
  const activeSkip = useMemo(
    () => skipSegments.find((s) => currentTime >= s.start && currentTime < s.end - 1) || null,
    [skipSegments, currentTime],
  );

  const nextEpisode = useMemo(() => {
    if (!playerTarget?.episodeList?.length) return null;
    const idx = playerTarget.episodeList.indexOf(episode);
    return idx >= 0 && idx + 1 < playerTarget.episodeList.length ? playerTarget.episodeList[idx + 1] : null;
  }, [playerTarget, episode]);

  if (!playerTarget) return null;

  return (
    <div
      ref={containerRef}
      className="fixed inset-0 z-50 bg-black flex flex-col select-none"
      onMouseMove={bumpHud}
      onClick={bumpHud}
    >
      {/* Video Element */}
      <video
        ref={videoRef}
        playsInline
        {...({ 'webkit-playsinline': 'true' } as React.VideoHTMLAttributes<HTMLVideoElement>)}
        crossOrigin="anonymous"
        className="w-full h-full object-contain bg-black"
        onError={() => {
          if (hlsRef.current) return; // hls.js handles its own error recovery/fallback
          if (!activeCandidate) return;
          if (selectedIdx + 1 < candidates.length) {
            showToast(lang === 'ar' ? 'جاري التبديل لسيرفر آخر...' : 'Switching server...', 'default');
            setSelectedIdx((prev) => prev + 1);
          } else {
            setStreamError(
              lang === 'ar'
                ? 'تعذر تشغيل هذا المصدر على متصفحك.'
                : 'This stream could not be played in your browser.',
            );
          }
        }}
        onPlay={() => {
          setPlaying(true);
          if (partyRoom && canControl && !applyingRemoteRef.current) {
            void writeRoomPlaybackState(partyRoom.room_id, true, videoRef.current?.currentTime || 0);
          }
        }}
        onPause={() => {
          setPlaying(false);
          if (partyRoom && canControl && !applyingRemoteRef.current) {
            void writeRoomPlaybackState(partyRoom.room_id, false, videoRef.current?.currentTime || 0);
          }
        }}
        onTimeUpdate={(e) => {
          const v = e.currentTarget;
          setCurrentTime(v.currentTime);
          setDuration(v.duration || 0);
          const now = Date.now();
          if (now - lastSaveRef.current > 8000 && v.duration > 10) {
            lastSaveRef.current = now;
            recordPlaybackProgress(playerTarget.media, episode, v.currentTime, v.duration, playerTarget.episodeList);
          }
        }}
        onEnded={() => {
          if (videoRef.current && videoRef.current.duration > 10) {
            recordPlaybackProgress(playerTarget.media, episode, videoRef.current.duration, videoRef.current.duration, playerTarget.episodeList);
          }
          if (nextEpisode) setEpisode(nextEpisode);
        }}
      />

      {/* Subtitle Overlay */}
      {activeCueText && (
        <div className="absolute inset-x-6 bottom-24 sm:bottom-28 flex justify-center pointer-events-none">
          <div
            className="max-w-3xl text-center text-base sm:text-xl font-semibold text-white whitespace-pre-line px-4 py-1.5 rounded-xl bg-black/65 backdrop-blur-sm"
            style={{ textShadow: '0 2px 6px rgba(0,0,0,0.95)' }}
          >
            {activeCueText}
          </div>
        </div>
      )}

      {/* Loading / Error State */}
      {loadingStream && (
        <div className="absolute inset-0 flex flex-col items-center justify-center gap-3 bg-black/70 pointer-events-none">
          <Loader2 className="w-8 h-8 text-white animate-spin" />
          <div className="text-sm text-zinc-300">{t.loading}</div>
        </div>
      )}
      {streamError && !loadingStream && (
        <div className="absolute inset-0 flex flex-col items-center justify-center gap-4 bg-black/85 p-6 text-center z-20">
          <div className="text-sm text-red-400 max-w-md">{streamError}</div>
          <div className="flex flex-wrap items-center justify-center gap-2.5">
            <button
              onClick={() => {
                setStreamError('');
                setRetryNonce((n) => n + 1);
              }}
              className="px-5 py-2 rounded-xl bg-white text-black text-xs font-bold"
            >
              {t.retry}
            </button>
            {candidates.length > 1 && (
              <button
                onClick={() => setActivePanel('sources')}
                className="px-5 py-2 rounded-xl bg-white/15 border border-white/20 text-white text-xs font-bold"
              >
                {t.switchServer}
              </button>
            )}
            <button
              onClick={() => openPlayer(null)}
              className="px-5 py-2 rounded-xl bg-white/10 text-zinc-200 text-xs font-bold"
            >
              {t.close}
            </button>
          </div>
        </div>
      )}

      {/* Skip Intro / Outro Floating Button */}
      {activeSkip && (
        <button
          onClick={(e) => {
            e.stopPropagation();
            handleSeek(activeSkip.end);
          }}
          className="absolute end-5 bottom-28 z-20 glass-pill px-4 py-2 rounded-full text-xs sm:text-sm font-bold text-white flex items-center gap-1.5 hover:bg-white hover:text-black transition"
        >
          <FastForward className="w-4 h-4" />
          <span>{activeSkip.kind === 'outro' || activeSkip.kind === 'ed' ? t.skipOutro : t.skipIntro}</span>
        </button>
      )}

      {/* Top HUD */}
      <div
        className={`absolute inset-x-0 top-0 z-20 pt-safe px-4 py-4 bg-gradient-to-b from-black/90 via-black/45 to-transparent flex items-center justify-between gap-3 transition-opacity duration-300 ${
          showHud ? 'opacity-100' : 'opacity-0 pointer-events-none'
        }`}
      >
        <div className="flex items-center gap-3 min-w-0">
          <button
            onClick={() => {
              if (partyRoom) void handleLeaveParty();
              openPlayer(null);
            }}
            className="w-10 h-10 rounded-full bg-black/60 border border-white/15 flex items-center justify-center text-white hover:bg-white/20 shrink-0"
          >
            <X className="w-5 h-5" />
          </button>
          <div className="min-w-0">
            <div className="text-sm sm:text-base font-bold text-white truncate">{playerTarget.media.title}</div>
            <div className="text-xs text-zinc-400">
              {playerTarget.media.media_kind === 'Movie' ? 'MOVIE' : `EP ${episode}`}
              {activeCandidate ? ` • ${activeCandidate.server} (${activeCandidate.quality})` : ''}
              {partyRoom ? ` • Party #${partyRoom.room_id} (${partyRoom.members.length})` : ''}
            </div>
          </div>
        </div>

        <div className="flex items-center gap-1.5 sm:gap-2 shrink-0">
          <button
            onClick={(e) => {
              e.stopPropagation();
              startWebDownload(playerTarget.media, episode, mode, activeCandidate || undefined);
            }}
            title={t.download}
            className="p-2.5 rounded-full bg-black/60 text-white border border-white/15 hover:bg-white/15"
          >
            <Download className="w-4 h-4" />
          </button>
          <button
            onClick={(e) => {
              e.stopPropagation();
              toggleNightAudio();
            }}
            title={t.nightAudio}
            className={`p-2.5 rounded-full border transition ${nightAudio ? 'bg-white text-black border-white' : 'bg-black/60 text-white border-white/15 hover:bg-white/15'}`}
          >
            <Moon className="w-4 h-4" />
          </button>
          <button
            onClick={(e) => {
              e.stopPropagation();
              handleFrameCapture();
            }}
            title={t.frameCapture}
            className="p-2.5 rounded-full bg-black/60 text-white border border-white/15 hover:bg-white/15"
          >
            <Camera className="w-4 h-4" />
          </button>
          <button
            onClick={(e) => {
              e.stopPropagation();
              setActivePanel((p) => (p === 'party' ? 'none' : 'party'));
            }}
            title="Watch Party"
            className={`p-2.5 rounded-full border transition ${partyRoom ? 'bg-emerald-500/25 text-emerald-300 border-emerald-400/50' : 'bg-black/60 text-white border-white/15 hover:bg-white/15'}`}
          >
            <Users className="w-4 h-4" />
          </button>
        </div>
      </div>

      {/* Bottom HUD */}
      <div
        className={`absolute inset-x-0 bottom-0 z-20 pb-safe px-4 py-4 bg-gradient-to-t from-black/95 via-black/60 to-transparent space-y-2.5 transition-opacity duration-300 ${
          showHud ? 'opacity-100' : 'opacity-0 pointer-events-none'
        }`}
      >
        <div className="flex items-center gap-3">
          <span className="text-[11px] font-mono text-zinc-300 w-12 text-center">{fmtTime(currentTime)}</span>
          <input
            type="range"
            className="ema-slider flex-1"
            min={0}
            max={duration || 1}
            step={0.5}
            value={Math.min(currentTime, duration || 1)}
            onChange={(e) => handleSeek(Number(e.target.value))}
          />
          <span className="text-[11px] font-mono text-zinc-400 w-12 text-center">{fmtTime(duration)}</span>
        </div>

        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <button
              onClick={(e) => {
                e.stopPropagation();
                togglePlay();
              }}
              className="w-10 h-10 rounded-full bg-white text-black flex items-center justify-center hover:bg-zinc-200 transition"
            >
              {playing ? <Pause className="w-5 h-5 fill-black" /> : <Play className="w-5 h-5 fill-black" />}
            </button>
            <button
              onClick={(e) => {
                e.stopPropagation();
                if (videoRef.current) {
                  videoRef.current.muted = !muted;
                  setMuted(!muted);
                }
              }}
              className="p-2.5 rounded-full text-white hover:bg-white/15"
            >
              {muted ? <VolumeX className="w-5 h-5" /> : <Volume2 className="w-5 h-5" />}
            </button>
            {nextEpisode && (
              <button
                onClick={(e) => {
                  e.stopPropagation();
                  setEpisode(nextEpisode);
                }}
                className="px-3 py-1.5 rounded-full bg-white/10 hover:bg-white/20 text-xs font-semibold text-white flex items-center gap-1"
              >
                <SkipForward className="w-3.5 h-3.5" />
                <span>{t.nextEpisode}</span>
              </button>
            )}
          </div>

          <div className="flex items-center gap-1.5">
            <button
              onClick={(e) => {
                e.stopPropagation();
                setActivePanel((p) => (p === 'subs' ? 'none' : 'subs'));
              }}
              className={`px-3 py-1.5 rounded-full text-xs font-semibold flex items-center gap-1 ${activePanel === 'subs' ? 'bg-white text-black' : 'bg-white/10 text-white'}`}
            >
              <Subtitles className="w-3.5 h-3.5" />
              <span className="hidden sm:inline">{t.subtitles}</span>
            </button>
            <button
              onClick={(e) => {
                e.stopPropagation();
                setActivePanel((p) => (p === 'sources' ? 'none' : 'sources'));
              }}
              className={`px-3 py-1.5 rounded-full text-xs font-semibold ${activePanel === 'sources' ? 'bg-white text-black' : 'bg-white/10 text-white'}`}
            >
              {t.server}
            </button>
            <button
              onClick={(e) => {
                e.stopPropagation();
                void toggleFullscreen();
              }}
              className="p-2 rounded-full text-white hover:bg-white/15"
            >
              {fullscreen ? <Minimize className="w-5 h-5" /> : <Maximize className="w-5 h-5" />}
            </button>
          </div>
        </div>
      </div>

      {/* Subtitles / Sources / Watch Party Popover */}
      {activePanel !== 'none' && (
        <div
          className="absolute end-4 top-20 z-30 w-72 max-h-[65vh] overflow-y-auto glass-card rounded-2xl p-4 border border-white/20 space-y-3"
          onClick={(e) => e.stopPropagation()}
        >
          <div className="flex items-center justify-between">
            <span className="text-xs font-bold text-white uppercase tracking-wider">
              {activePanel === 'subs' ? t.subtitles : activePanel === 'sources' ? t.server : 'Watch Party'}
            </span>
            <button onClick={() => setActivePanel('none')} className="text-zinc-400 hover:text-white">
              <X className="w-4 h-4" />
            </button>
          </div>

          {activePanel === 'subs' && (
            <div className="space-y-2">
              <button
                onClick={() => setActiveSubId('off')}
                className={`w-full text-start px-3 py-2 rounded-xl text-xs ${activeSubId === 'off' ? 'bg-white text-black font-bold' : 'bg-white/5 text-zinc-200'}`}
              >
                {t.off}
              </button>
              {subOptions.map((o) => (
                <button
                  key={o.id}
                  onClick={() => setActiveSubId(o.id)}
                  className={`w-full text-start px-3 py-2 rounded-xl text-xs truncate ${activeSubId === o.id ? 'bg-white text-black font-bold' : 'bg-white/5 text-zinc-200'}`}
                >
                  {o.label}
                </button>
              ))}
              <div className="pt-2 border-t border-white/10 flex items-center justify-between text-xs text-zinc-300">
                <span>Sync: {subOffset.toFixed(1)}s</span>
                <div className="flex gap-1">
                  <button onClick={() => setSubOffset((v) => v - 0.5)} className="px-2 py-1 rounded bg-white/10">-0.5</button>
                  <button onClick={() => setSubOffset(0)} className="px-2 py-1 rounded bg-white/10">0</button>
                  <button onClick={() => setSubOffset((v) => v + 0.5)} className="px-2 py-1 rounded bg-white/10">+0.5</button>
                </div>
              </div>
            </div>
          )}

          {activePanel === 'sources' && (
            <div className="space-y-2">
              {playerTarget.media.media_kind === 'Anime' && (
                <div className="flex gap-1.5 pb-2 border-b border-white/10">
                  <button onClick={() => setMode('sub')} className={`flex-1 py-1.5 rounded-lg text-xs font-semibold ${mode === 'sub' ? 'bg-white text-black' : 'bg-white/10 text-zinc-300'}`}>
                    {t.sub}
                  </button>
                  <button onClick={() => setMode('dub')} className={`flex-1 py-1.5 rounded-lg text-xs font-semibold ${mode === 'dub' ? 'bg-white text-black' : 'bg-white/10 text-zinc-300'}`}>
                    {t.dub}
                  </button>
                </div>
              )}
              {candidates.map((c, idx) => (
                <button
                  key={`${c.server}-${c.quality}-${idx}`}
                  onClick={() => setSelectedIdx(idx)}
                  className={`w-full text-start px-3 py-2 rounded-xl text-xs flex items-center justify-between ${
                    idx === selectedIdx ? 'bg-white text-black font-bold' : 'bg-white/5 text-zinc-200 hover:bg-white/10'
                  }`}
                >
                  <span>{c.server} — {c.quality}</span>
                  {c.subtitle.type === 'native_ar' && <span className="text-[10px] px-1.5 rounded bg-emerald-500/20 text-emerald-400">AR</span>}
                </button>
              ))}
            </div>
          )}

          {activePanel === 'party' && (
            <div className="space-y-3">
              {!partyRoom ? (
                <button
                  onClick={() => void handleStartParty()}
                  className="w-full py-2.5 rounded-xl bg-white text-black text-xs font-bold"
                >
                  {t.createParty}
                </button>
              ) : (
                <>
                  <div className="flex items-center justify-between bg-black/60 rounded-xl px-3 py-2 border border-white/10">
                    <div>
                      <div className="text-[10px] text-zinc-400">{t.roomCode}</div>
                      <div className="text-base font-extrabold tracking-widest text-white">{partyRoom.room_id}</div>
                    </div>
                    <button
                      onClick={() => {
                        navigator.clipboard?.writeText(partyRoom.room_id);
                        setCopiedCode(true);
                        window.setTimeout(() => setCopiedCode(false), 1800);
                      }}
                      className="p-2 rounded-lg bg-white/10 text-white"
                    >
                      {copiedCode ? <Check className="w-4 h-4 text-emerald-400" /> : <Copy className="w-4 h-4" />}
                    </button>
                  </div>

                  <div className="text-xs text-zinc-300 space-y-1">
                    {partyRoom.members.map((m) => (
                      <div key={m.uid} className="flex items-center justify-between">
                        <span>{m.name}</span>
                        {m.uid === partyRoom.host_uid && <span className="text-[10px] text-amber-300">HOST</span>}
                      </div>
                    ))}
                  </div>

                  {isHost && (
                    <label className="flex items-center justify-between text-xs text-zinc-200">
                      <span>{t.allowGuests}</span>
                      <input
                        type="checkbox"
                        checked={partyRoom.allow_guests_control}
                        onChange={(e) => void writeRoomAllowGuestsControl(partyRoom.room_id, e.target.checked)}
                      />
                    </label>
                  )}

                  {session && (socialInbox?.friends?.length || 0) > 0 && (
                    <button
                      onClick={() => setInviteOpen((v) => !v)}
                      className="w-full py-2 rounded-xl bg-white/10 text-white text-xs font-semibold"
                    >
                      {t.inviteFriends}
                    </button>
                  )}
                  {inviteOpen && socialInbox && (
                    <div className="space-y-1">
                      {socialInbox.friends.map((f) => (
                        <button
                          key={f.id}
                          onClick={async () => {
                            if (!session) return;
                            const res = await sendWatchPartyInvite(session, {
                              room_id: partyRoom.room_id,
                              receiver_ids: [f.id],
                              media_id: partyRoom.media.media_id,
                              media_type: partyRoom.media.media_type,
                              title: partyRoom.media.title,
                              episode_label: partyRoom.media.episode_label,
                              episode_number: partyRoom.media.episode_number,
                              source_id: partyRoom.media.source_id,
                              poster_url: partyRoom.media.poster_url,
                            });
                            showToast(res.ok ? `Invited ${f.name}` : res.error || 'Error', res.ok ? 'success' : 'error');
                          }}
                          className="w-full text-start px-2.5 py-1.5 rounded-lg bg-white/5 hover:bg-white/15 text-xs text-zinc-200"
                        >
                          + {f.name}
                        </button>
                      ))}
                    </div>
                  )}

                  <button
                    onClick={() => void sendRoomWaitPing(partyRoom.room_id, session?.name || 'Guest').then(() => showToast('انتظروني!'))}
                    className="w-full py-2 rounded-xl bg-amber-500/20 text-amber-300 border border-amber-400/30 text-xs font-bold flex items-center justify-center gap-1.5"
                  >
                    <Hand className="w-3.5 h-3.5" />
                    <span>{t.waitForMe}</span>
                  </button>

                  <button onClick={() => void handleLeaveParty()} className="w-full py-2 rounded-xl bg-red-500/15 text-red-300 text-xs font-semibold">
                    {t.leaveParty}
                  </button>
                </>
              )}
            </div>
          )}
        </div>
      )}
    </div>
  );
};
