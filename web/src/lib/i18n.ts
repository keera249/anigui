export type AppLang = 'ar' | 'en';

export interface Translations {
  openWebApp: string;
  downloadFor: string;
  downloadApk: string;
  downloadDesktop: string;
  viewAllReleases: string;
  latestRelease: string;
  changelog: string;
  allPlatforms: string;
  iosGuideTitle: string;
  iosGuideDesc: string;
  iosStep1: string;
  iosStep2: string;
  iosStep3: string;
  heroBadge: string;
  heroTitle: string;
  heroSubtitle: string;
  featuresTitle: string;
  featuresSubtitle: string;
  navHome: string;
  navDiscover: string;
  navLibrary: string;
  navSocial: string;
  navProfile: string;
  continueWatching: string;
  trendingAnime: string;
  latestAnime: string;
  topRatedAnime: string;
  trendingMovies: string;
  trendingSeries: string;
  seeAll: string;
  searchPlaceholder: string;
  all: string;
  anime: string;
  movies: string;
  series: string;
  filters: string;
  genres: string;
  status: string;
  ongoing: string;
  completed: string;
  any: string;
  year: string;
  minRating: string;
  sortBy: string;
  mostPopular: string;
  topRated: string;
  newest: string;
  loadMore: string;
  play: string;
  resume: string;
  watched: string;
  markWatched: string;
  unmarkWatched: string;
  episodes: string;
  season: string;
  watchOrder: string;
  recommend: string;
  statusLists: string;
  collections: string;
  createList: string;
  createCollection: string;
  profileLock: string;
  friends: string;
  requests: string;
  inbox: string;
  watchInvites: string;
  addFriend: string;
  joinParty: string;
  createParty: string;
  roomCode: string;
  leaveParty: string;
  waitForMe: string;
  allowGuests: string;
  inviteFriends: string;
  signIn: string;
  signOut: string;
  username: string;
  pin4: string;
  syncNow: string;
  synced: string;
  syncing: string;
  monthlyRecap: string;
  exportPng: string;
  theme: string;
  language: string;
  downloadsLanding: string;
  noResults: string;
  loading: string;
  skipIntro: string;
  skipOutro: string;
  nextEpisode: string;
  subtitles: string;
  nightAudio: string;
  frameCapture: string;
  server: string;
  quality: string;
  sub: string;
  dub: string;
  off: string;
  changePin: string;
  currentPin: string;
  newPin: string;
  save: string;
  cancel: string;
  close: string;
  copyCode: string;
  copied: string;
  tasteMatch: string;
  hoursWatched: string;
  episodesWatched: string;
  moviesWatched: string;
  completionRate: string;
  longestStreak: string;
  activeDays: string;
  topGenre: string;
  days: string;
  mins: string;
  dismiss: string;
  guestModeNote: string;
  changeAvatar: string;
  download: string;
  downloading: string;
  downloadComplete: string;
  downloadFailed: string;
  mergingFile: string;
  resolvingStream: string;
  iosDownloadNotice: string;
  retry: string;
  switchServer: string;
  accept: string;
  view: string;
  open: string;
  joinNow: string;
  ignore: string;
}

const AR: Translations = {
  openWebApp: 'افتح في المتصفح',
  downloadFor: 'تحميل لـ',
  downloadApk: 'تحميل APK للأندرويد',
  downloadDesktop: 'تحميل نسخة سطح المكتب',
  viewAllReleases: 'عرض جميع الإصدارات',
  latestRelease: 'أحدث إصدار',
  changelog: 'ملاحظات الإصدار',
  allPlatforms: 'جميع المنصات',
  iosGuideTitle: 'تثبيت E-MA على آيفون (iOS)',
  iosGuideDesc: 'افتح نسخه الويب في Safari ثم أضفها للشاشة الرئيسية لتجربة تطبيق كاملة بدون شريط المتصفح.',
  iosStep1: 'اضغط زر المشاركة (Share) أسفل Safari',
  iosStep2: 'اختر «إضافة إلى الشاشة الرئيسية»',
  iosStep3: 'اضغط «إضافة» وسيعمل E-MA كتطبيق OLED كامل',
  heroBadge: 'إصدار الويب + PWA',
  heroTitle: 'سينما الأنمي والمسلسلات بتجربة Obsidian Black نقية',
  heroSubtitle: 'شاهد الأنمي والأفلام والمسلسلات بواجهة سوداء OLED فاخرة، مزامنة سحابية فورية بين جميع أجهزتك، حفلات مشاهدة مباشرة، وترجمة عربية احترافية.',
  featuresTitle: 'مميزات E-MA',
  featuresSubtitle: 'تجربة واحدة متكاملة عبر الويب، الآيفون، الأندرويد، وسطح المكتب',
  navHome: 'الرئيسية',
  navDiscover: 'استكشاف',
  navLibrary: 'مكتبتي',
  navSocial: 'الأصدقاء',
  navProfile: 'حسابي',
  continueWatching: 'متابعة المشاهدة',
  trendingAnime: 'أنمي رائج الآن',
  latestAnime: 'أحدث الحلقات',
  topRatedAnime: 'الأعلى تقييماً',
  trendingMovies: 'أفلام رائجة',
  trendingSeries: 'مسلسلات رائجة',
  seeAll: 'عرض الكل',
  searchPlaceholder: 'ابحث عن أنمي، فيلم أو مسلسل...',
  all: 'الكل',
  anime: 'أنمي',
  movies: 'أفلام',
  series: 'مسلسلات',
  filters: 'تصفية',
  genres: 'التصنيفات',
  status: 'الحالة',
  ongoing: 'مستمر',
  completed: 'مكتمل',
  any: 'الكل',
  year: 'السنة',
  minRating: 'الحد الأدنى للتقييم',
  sortBy: 'ترتيب حسب',
  mostPopular: 'الأكثر شعبية',
  topRated: 'الأعلى تقييماً',
  newest: 'الأحدث',
  loadMore: 'عرض المزيد',
  play: 'تشغيل',
  resume: 'متابعة',
  watched: 'تمت المشاهدة',
  markWatched: 'تحديد كمشاهد',
  unmarkWatched: 'إلغاء المشاهدة',
  episodes: 'الحلقات',
  season: 'الموسم',
  watchOrder: 'ترتيب المشاهدة',
  recommend: 'اقتراح لصديق',
  statusLists: 'قوائم الحالة',
  collections: 'المجموعات',
  createList: 'قائمة جديدة',
  createCollection: 'مجموعة جديدة',
  profileLock: 'قفل الحساب (خاص)',
  friends: 'الأصدقاء',
  requests: 'الطلبات',
  inbox: 'الوارد',
  watchInvites: 'دعوات المشاهدة',
  addFriend: 'إضافة صديق',
  joinParty: 'انضمام لغرفة',
  createParty: 'إنشاء حفلة مشاهدة',
  roomCode: 'رمز الغرفة',
  leaveParty: 'مغادرة الغرفة',
  waitForMe: 'انتظروني',
  allowGuests: 'السماح للضيوف بالتحكم',
  inviteFriends: 'دعوة أصدقاء',
  signIn: 'تسجيل الدخول',
  signOut: 'تسجيل الخروج',
  username: 'اسم المستخدم',
  pin4: 'رمز PIN من 4 أرقام',
  syncNow: 'مزامنة الآن',
  synced: 'متزامن',
  syncing: 'جاري المزامنة...',
  monthlyRecap: 'ملخصك الشهري (E-MA Wrapped)',
  exportPng: 'تصدير كصورة PNG',
  theme: 'المظهر',
  language: 'اللغة',
  downloadsLanding: 'التحميلات والصفحة الرئيسية',
  noResults: 'لا توجد نتائج مطابقة',
  loading: 'جاري التحميل...',
  skipIntro: 'تخطي المقدمة',
  skipOutro: 'تخطي النهاية',
  nextEpisode: 'الحلقة التالية',
  subtitles: 'الترجمة',
  nightAudio: 'الوضع الليلي للصوت',
  frameCapture: 'التقاط إطار نقي',
  server: 'السيرفر',
  quality: 'الجودة',
  sub: 'مترجم',
  dub: 'مدبلج',
  off: 'إيقاف',
  changePin: 'تغيير رمز PIN',
  currentPin: 'الرمز الحالي',
  newPin: 'الرمز الجديد',
  save: 'حفظ',
  cancel: 'إلغاء',
  close: 'إغلاق',
  copyCode: 'نسخ الرمز',
  copied: 'تم النسخ',
  tasteMatch: 'تطابق الذوق',
  hoursWatched: 'ساعات المشاهدة',
  episodesWatched: 'حلقات مكتملة',
  moviesWatched: 'أفلام مكتملة',
  completionRate: 'معدل الإكمال',
  longestStreak: 'أطول سلسلة أيام',
  activeDays: 'أيام النشاط',
  topGenre: 'التصنيف المفضل',
  days: 'أيام',
  mins: 'دقيقة',
  dismiss: 'إخفاء',
  guestModeNote: 'سجّل الدخول لحفظ مكتبتك ومزامنة الحلقات المشاهدة عبر جميع أجهزتك.',
  changeAvatar: 'تغيير الصورة الرمزية',
  download: 'تحميل',
  downloading: 'جاري التحميل',
  downloadComplete: 'اكتمل التحميل',
  downloadFailed: 'فشل التحميل',
  mergingFile: 'جاري دمج المقاطع...',
  resolvingStream: 'جاري تجهيز رابط التحميل...',
  iosDownloadNotice: 'ملاحظة: متصفح Safari على iOS قد يحد من حجم الملفات الكبيرة جداً في الذاكرة.',
  retry: 'إعادة المحاولة',
  switchServer: 'تبديل السيرفر',
  accept: 'قبول',
  view: 'عرض',
  open: 'فتح',
  joinNow: 'انضمام',
  ignore: 'تجاهل',
};

const EN: Translations = {
  openWebApp: 'Open in Browser',
  downloadFor: 'Download for',
  downloadApk: 'Download APK for Android',
  downloadDesktop: 'Download Desktop',
  viewAllReleases: 'View All Releases',
  latestRelease: 'Latest Release',
  changelog: 'Release Notes',
  allPlatforms: 'All Platforms',
  iosGuideTitle: 'Install E-MA on iPhone (iOS)',
  iosGuideDesc: 'Open the web app in Safari and add it to your Home Screen for a true full-screen OLED app experience.',
  iosStep1: 'Tap the Share button in Safari',
  iosStep2: 'Select "Add to Home Screen"',
  iosStep3: 'Tap "Add" to launch E-MA like a native app',
  heroBadge: 'Web App + PWA',
  heroTitle: 'Pure Obsidian Black Streaming for Anime, Movies & Series',
  heroSubtitle: 'Stream effortlessly in true OLED black with instant cross-device sync, live Watch Parties, Arabic subtitles, and Night Audio Mode.',
  featuresTitle: 'E-MA Highlights',
  featuresSubtitle: 'One seamless experience across Web, iPhone, Android & Desktop',
  navHome: 'Home',
  navDiscover: 'Discover',
  navLibrary: 'Library',
  navSocial: 'Friends',
  navProfile: 'Profile',
  continueWatching: 'Continue Watching',
  trendingAnime: 'Trending Anime',
  latestAnime: 'Latest Episodes',
  topRatedAnime: 'Top Rated',
  trendingMovies: 'Trending Movies',
  trendingSeries: 'Trending Series',
  seeAll: 'See All',
  searchPlaceholder: 'Search anime, movies or series...',
  all: 'All',
  anime: 'Anime',
  movies: 'Movies',
  series: 'Series',
  filters: 'Filters',
  genres: 'Genres',
  status: 'Status',
  ongoing: 'Ongoing',
  completed: 'Completed',
  any: 'Any',
  year: 'Year',
  minRating: 'Min Rating',
  sortBy: 'Sort By',
  mostPopular: 'Most Popular',
  topRated: 'Top Rated',
  newest: 'Newest',
  loadMore: 'Load More',
  play: 'Play',
  resume: 'Resume',
  watched: 'Watched',
  markWatched: 'Mark Watched',
  unmarkWatched: 'Unmark',
  episodes: 'Episodes',
  season: 'Season',
  watchOrder: 'Watch Order',
  recommend: 'Recommend',
  statusLists: 'Status Lists',
  collections: 'Collections',
  createList: 'New List',
  createCollection: 'New Collection',
  profileLock: 'Private Profile Lock',
  friends: 'Friends',
  requests: 'Requests',
  inbox: 'Inbox',
  watchInvites: 'Watch Invites',
  addFriend: 'Add Friend',
  joinParty: 'Join Room',
  createParty: 'Start Watch Party',
  roomCode: 'Room Code',
  leaveParty: 'Leave Party',
  waitForMe: 'انتظروني (Wait)',
  allowGuests: 'Allow Guests Control',
  inviteFriends: 'Invite Friends',
  signIn: 'Sign In',
  signOut: 'Sign Out',
  username: 'Username',
  pin4: '4-Digit PIN',
  syncNow: 'Sync Now',
  synced: 'Synced',
  syncing: 'Syncing...',
  monthlyRecap: 'Monthly Recap (E-MA Wrapped)',
  exportPng: 'Export PNG',
  theme: 'Theme',
  language: 'Language',
  downloadsLanding: 'Downloads & Landing',
  noResults: 'No matching results',
  loading: 'Loading...',
  skipIntro: 'Skip Intro',
  skipOutro: 'Skip Outro',
  nextEpisode: 'Next Episode',
  subtitles: 'Subtitles',
  nightAudio: 'Night Audio Mode',
  frameCapture: 'Clean Frame Capture',
  server: 'Server',
  quality: 'Quality',
  sub: 'Sub',
  dub: 'Dub',
  off: 'Off',
  changePin: 'Change PIN',
  currentPin: 'Current PIN',
  newPin: 'New PIN',
  save: 'Save',
  cancel: 'Cancel',
  close: 'Close',
  copyCode: 'Copy Code',
  copied: 'Copied',
  tasteMatch: 'Taste Match',
  hoursWatched: 'Hours Watched',
  episodesWatched: 'Episodes Watched',
  moviesWatched: 'Movies Watched',
  completionRate: 'Completion',
  longestStreak: 'Longest Streak',
  activeDays: 'Active Days',
  topGenre: 'Top Genre',
  days: 'days',
  mins: 'min',
  dismiss: 'Dismiss',
  guestModeNote: 'Sign in to sync your library, resume points, and watched episodes across devices.',
  changeAvatar: 'Change Avatar',
  download: 'Download',
  downloading: 'Downloading',
  downloadComplete: 'Download ready',
  downloadFailed: 'Download failed',
  mergingFile: 'Merging segments...',
  resolvingStream: 'Preparing download stream...',
  iosDownloadNotice: 'Note: iOS Safari may limit memory for very large files.',
  retry: 'Retry',
  switchServer: 'Switch Server',
  accept: 'Accept',
  view: 'View',
  open: 'Open',
  joinNow: 'Join',
  ignore: 'Ignore',
};

export function getTranslations(lang: AppLang): Translations {
  return lang === 'ar' ? AR : EN;
}

export const GENRE_CATALOG = [
  { key: 'action', labelAr: 'أكشن', labelEn: 'Action', anilist: 'Action', cinemeta: 'Action' },
  { key: 'adventure', labelAr: 'مغامرة', labelEn: 'Adventure', anilist: 'Adventure', cinemeta: 'Adventure' },
  { key: 'comedy', labelAr: 'كوميديا', labelEn: 'Comedy', anilist: 'Comedy', cinemeta: 'Comedy' },
  { key: 'drama', labelAr: 'دراما', labelEn: 'Drama', anilist: 'Drama', cinemeta: 'Drama' },
  { key: 'fantasy', labelAr: 'فانتازيا', labelEn: 'Fantasy', anilist: 'Fantasy', cinemeta: 'Fantasy' },
  { key: 'scifi', labelAr: 'خيال علمي', labelEn: 'Sci-Fi', anilist: 'Sci-Fi', cinemeta: 'Sci-Fi' },
  { key: 'romance', labelAr: 'رومانسي', labelEn: 'Romance', anilist: 'Romance', cinemeta: 'Romance' },
  { key: 'mystery', labelAr: 'غموض', labelEn: 'Mystery', anilist: 'Mystery', cinemeta: 'Mystery' },
  { key: 'thriller', labelAr: 'إثارة', labelEn: 'Thriller', anilist: 'Thriller', cinemeta: 'Thriller' },
  { key: 'horror', labelAr: 'رعب', labelEn: 'Horror', anilist: 'Horror', cinemeta: 'Horror' },
  { key: 'sports', labelAr: 'رياضة', labelEn: 'Sports', anilist: 'Sports', cinemeta: 'Sport' },
  { key: 'crime', labelAr: 'جريمة', labelEn: 'Crime', anilist: '', cinemeta: 'Crime' },
  { key: 'animation', labelAr: 'رسوم متحركة', labelEn: 'Animation', anilist: '', cinemeta: 'Animation' },
  { key: 'supernatural', labelAr: 'خارق للطبيعة', labelEn: 'Supernatural', anilist: 'Supernatural', cinemeta: '' },
  { key: 'psychological', labelAr: 'نفسي', labelEn: 'Psychological', anilist: 'Psychological', cinemeta: '' },
  { key: 'slice_of_life', labelAr: 'شريحة من الحياة', labelEn: 'Slice of Life', anilist: 'Slice of Life', cinemeta: '' },
] as const;

export function findGenreLabel(raw: string, lang: AppLang): string {
  const norm = raw.trim().toLowerCase().replace(/[_-]/g, ' ');
  const hit = GENRE_CATALOG.find(
    (g) =>
      g.key === raw.toLowerCase() ||
      g.labelEn.toLowerCase() === norm ||
      g.anilist.toLowerCase() === norm ||
      g.cinemeta.toLowerCase() === norm ||
      g.labelAr === raw.trim(),
  );
  if (hit) return lang === 'ar' ? hit.labelAr : hit.labelEn;
  return raw;
}
