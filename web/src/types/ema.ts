export type MediaKind = 'Anime' | 'Movie' | 'Series';
export type MediaFilter = 'all' | 'anime' | 'movie' | 'series';
export type WatchMode = 'sub' | 'dub';
export type DiscoveryCategory = 'latest' | 'trending' | 'top';
export type AppTab = 'home' | 'discover' | 'library' | 'social' | 'profile';

export interface AnimeSearchResult {
  anime_id: string;
  anilist_id: string;
  miruro_id: string;
  mal_id: string;
  title: string;
  english_title?: string | null;
  romaji_title?: string | null;
  format?: string | null;
  cover_url?: string | null;
  banner_url?: string | null;
  score?: number | null;
  total_episodes?: number | null;
  season_year?: number | null;
  genres: string[];
  description?: string | null;
  media_kind: MediaKind;
  media_status?: string | null;
  imdb_id?: string | null;
  tmdb_id?: string | null;
}

export interface NextEpisodeInfo {
  anilist_id: string;
  media_kind: MediaKind;
  episode_number?: number | null;
  season_number?: number | null;
  episode_name?: string | null;
  airing_at_unix: number;
  air_date_ymd?: string | null;
  date_only: boolean;
  media_status: string;
  fetched_at_unix: number;
}

export interface SeriesEpisodeMeta {
  season: number;
  episode: number;
  token: string;
  title: string;
  overview?: string | null;
  released?: string | null;
  thumbnail?: string | null;
}

export interface FranchiseEntry {
  anilist_id: string;
  title: string;
  relation_type: string;
  format?: string | null;
  season_year?: number | null;
  total_episodes?: number | null;
  score?: number | null;
  cover_url?: string | null;
  media_kind: MediaKind;
  imdb_id?: string | null;
  tmdb_id?: string | null;
}

export interface DiscoveryFeed {
  latest_releases: AnimeSearchResult[];
  trending: AnimeSearchResult[];
  top_rated: AnimeSearchResult[];
}

export type RawSubtitleRef =
  | { type: 'none' }
  | { type: 'native_ar'; url: string }
  | { type: 'en'; url: string };

export interface StreamCandidate {
  quality: string;
  server: string;
  video_url: string;
  referer: string;
  origin: string;
  is_hls: boolean;
  audio_url: string;
  subtitle: RawSubtitleRef;
  skip_times: string;
  user_agent: string;
}

export interface SkipSegment {
  kind: string;
  start: number;
  end: number;
}

export interface SubtitleOption {
  id: string;
  label: string;
  lang: 'ar' | 'en';
  url: string;
  source: 'stream' | 'subdl';
  referer?: string;
  origin?: string;
  ep?: string;
}

export interface SubtitleCue {
  start: number;
  end: number;
  text: string;
}

export interface StatusList {
  id: string;
  name: string;
  is_default: boolean;
  items: string[];
  updated_at?: number;
  item_updated_at?: Record<string, number>;
  visible_to_friends?: boolean;
  privacy_updated_at?: number;
}

export interface AnimeCollection {
  id: string;
  name: string;
  items: string[];
  updated_at?: number;
  item_updated_at?: Record<string, number>;
  visible_to_friends?: boolean;
  privacy_updated_at?: number;
}

export interface LibraryState {
  version: number;
  status_lists: StatusList[];
  collections: AnimeCollection[];
  catalog: Record<string, AnimeSearchResult>;
  status_tombstones: Record<string, number>;
  deleted_list_ids: Record<string, number>;
  collection_removals: Record<string, Record<string, number>>;
  deleted_collection_ids: Record<string, number>;
  profile_locked: boolean;
  profile_locked_updated_at: number;
}

export interface ResumeInfo {
  pos_secs: number;
  duration_secs: number;
  saved_at: number;
  pos_str: string;
}

export interface HistoryEntry {
  ep_no: string;
  anilist_id: string;
  title: string;
  timestamp: number;
  resume?: ResumeInfo | null;
}

export interface HiddenCwEntry {
  ep_no: string;
  history_timestamp: number;
  hidden_at: number;
}

export interface CanonicalWatchedEpisodeEntry {
  watched: boolean;
  updatedAt: number;
  auto_cascaded?: boolean;
}

export interface ProfileSyncBundle {
  profile_id: string;
  schema_version: number;
  rev: number;
  updated_at: number;
  library_json: string | null;
  ani_hsts: string | null;
  cw_hidden_json: string | null;
  resume_files: Record<string, string>;
  resume_tombstones: Record<string, number>;
  deleted_continue_watching: Record<string, number>;
  history_tombstones: Record<string, number>;
  bookmarks_json: string | null;
  bookmark_tombstones: Record<string, number>;
  watchedEpisodes: Record<string, CanonicalWatchedEpisodeEntry>;
  watched_episodes_json: string | null;
  watched_episode_tombstones: Record<string, number>;
}

export interface PublicProfile {
  id: string;
  name: string;
  is_admin: boolean;
  using_default_pin: boolean;
  avatar: string | null;
  updated_at: number;
}

export interface SessionCredentials extends PublicProfile {
  pin_hash: string;
}

export interface FriendEntry {
  id: string;
  name: string;
  avatar: string | null;
}

export interface FriendRequestEntry {
  friendship_id: number;
  user_id: string;
  name: string;
  avatar: string | null;
  created_at: number;
}

export interface RecommendationEntry {
  id: number;
  sender_id: string;
  sender_name: string;
  sender_avatar: string | null;
  media_id: string;
  media_type: 'anime' | 'series' | 'movie';
  title: string;
  poster_url: string | null;
  note: string;
  is_read: boolean;
  created_at: number;
}

export interface WatchInviteEntry {
  id: number;
  room_id: string;
  sender_id: string;
  sender_name: string;
  sender_avatar: string | null;
  media_id: string;
  media_type: 'anime' | 'series' | 'movie';
  title: string;
  episode_label: string | null;
  episode_number: number | null;
  source_id: string | null;
  poster_url: string | null;
  created_at: number;
  expires_at: number;
}

export interface BroadcastEntry {
  id: number;
  title: string;
  body: string;
  action_label: string | null;
  action_url: string | null;
  created_at: number;
}

export interface SocialInbox {
  recommendations: RecommendationEntry[];
  watch_invites: WatchInviteEntry[];
  friends: FriendEntry[];
  incoming_requests: FriendRequestEntry[];
  outgoing_requests: FriendRequestEntry[];
  unread_recommendations_count: number;
  pending_friend_requests_count: number;
  pending_watch_invites_count: number;
}

export interface FriendHistoryItem {
  id: string;
  ep: string;
  title: string;
  ts: number;
}

export interface WatchPartyMedia {
  media_id: string;
  media_type: 'anime' | 'series' | 'movie';
  title: string;
  episode_label: string;
  episode_number: number;
  source_id: string;
  poster_url: string;
}

export interface WatchPartyPlaybackState {
  is_playing: boolean;
  position_sec: number;
  updated_at: number;
}

export interface WatchPartyMember {
  uid: string;
  user_id: string;
  name: string;
  avatar: string | null;
  joined_at: number;
}

export interface WatchPartyPing {
  uid: string;
  name: string;
  message: string;
  ts: number;
}

export interface WatchPartyRoomSnapshot {
  room_id: string;
  host_uid: string;
  host_name: string;
  allow_guests_control: boolean;
  media: WatchPartyMedia;
  state: WatchPartyPlaybackState;
  members: WatchPartyMember[];
  pings: Record<string, WatchPartyPing>;
}

export interface SearchFilters {
  genres: string[];
  status: 'any' | 'ongoing' | 'completed';
  year: string; // '' | '2026' | '2020-2026' | '<2010'
  minRating: number; // 0 | 60 | 70 | 80 | 85
  sort: 'popular' | 'top_rated' | 'newest';
  animeFormat: 'any' | 'TV' | 'OVA' | 'ONA' | 'SPECIAL';
}

export interface GenreStat {
  key: string;
  label_ar: string;
  label_en: string;
  count: number;
  percent: number;
}

export interface WatchStats {
  total_hours: number;
  total_episodes_watched: number;
  anime_count: number;
  series_count: number;
  movies_count: number;
  top_genres: GenreStat[];
  completion_rate_percent: number;
  badge_ar: string;
  badge_en: string;
}

export interface RecapMonthKey {
  year: number;
  month: number;
}

export interface RecapTopTitle {
  anilist_id: string;
  title: string;
  cover_url?: string | null;
  media_kind: MediaKind;
  episodes_count: number;
  minutes_watched: number;
}

export interface MonthlyRecapStats {
  month_key: RecapMonthKey;
  total_minutes: number;
  completed_episodes: number;
  completed_movies: number;
  top_titles: RecapTopTitle[];
  top_genre: GenreStat | null;
  longest_streak_days: number;
  active_days: number;
}

export interface PlayerTarget {
  media: AnimeSearchResult;
  episode: string;
  episodeList: string[];
  seriesMeta?: SeriesEpisodeMeta[];
  mode: WatchMode;
  joinRoomId?: string;
  preferredSourceId?: string;
}
