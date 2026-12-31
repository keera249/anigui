import React, { useMemo, useState } from 'react';
import { FolderPlus, Lock, Plus, Unlock } from 'lucide-react';
import { MediaCard } from '../components/MediaCard';
import { extractAnilistId } from '../services/sync';
import { useApp } from '../state/AppContext';
import type { AnimeSearchResult } from '../types/ema';

export const LibraryView: React.FC = () => {
  const { t, lang, library, openDetails, createStatusList, createCollection, toggleProfileLock, showToast } = useApp();
  const [section, setSection] = useState<'status' | 'collections'>('status');
  const [activeListId, setActiveListId] = useState<string>('watching');
  const [activeColId, setActiveColId] = useState<string>(library.collections[0]?.id || 'favorites');
  const [newName, setNewName] = useState('');
  const [adding, setAdding] = useState(false);

  const items = useMemo<AnimeSearchResult[]>(() => {
    const rawIds =
      section === 'status'
        ? library.status_lists.find((l) => l.id === activeListId)?.items || []
        : library.collections.find((c) => c.id === activeColId)?.items || [];
    return rawIds
      .map((raw) => {
        const cid = extractAnilistId(raw);
        const cat = library.catalog[cid];
        if (cat) return cat;
        return {
          anime_id: cid,
          anilist_id: cid,
          miruro_id: '',
          mal_id: '',
          title: cid,
          genres: [],
          media_kind: cid.startsWith('mv_') ? 'Movie' : cid.startsWith('tv_') ? 'Series' : 'Anime',
        } as AnimeSearchResult;
      });
  }, [section, activeListId, activeColId, library]);

  const handleCreate = (e: React.FormEvent) => {
    e.preventDefault();
    if (!newName.trim()) return;
    if (section === 'status') createStatusList(newName);
    else createCollection(newName);
    setNewName('');
    setAdding(false);
    showToast(lang === 'ar' ? 'تمت الإضافة' : 'Created', 'success');
  };

  return (
    <div className="px-4 sm:px-6 pt-4 pb-8 max-w-6xl mx-auto">
      <div className="flex flex-wrap items-center justify-between gap-3 mb-5">
        <div className="inline-flex glass-card rounded-full p-1">
          <button
            onClick={() => setSection('status')}
            className={`px-4 py-1.5 rounded-full text-xs font-semibold transition ${
              section === 'status' ? 'bg-[var(--accent)] text-[var(--on-accent)]' : 'text-zinc-300'
            }`}
          >
            {t.statusLists}
          </button>
          <button
            onClick={() => setSection('collections')}
            className={`px-4 py-1.5 rounded-full text-xs font-semibold transition ${
              section === 'collections' ? 'bg-[var(--accent)] text-[var(--on-accent)]' : 'text-zinc-300'
            }`}
          >
            {t.collections}
          </button>
        </div>

        <div className="flex items-center gap-2">
          <button
            onClick={toggleProfileLock}
            className={`glass-card px-3 py-1.5 rounded-full text-xs font-medium flex items-center gap-1.5 transition ${
              library.profile_locked ? 'border-amber-400/50 text-amber-300' : 'text-zinc-300'
            }`}
          >
            {library.profile_locked ? <Lock className="w-3.5 h-3.5" /> : <Unlock className="w-3.5 h-3.5" />}
            <span>{t.profileLock}</span>
          </button>
          <button
            onClick={() => setAdding((v) => !v)}
            className="glass-card px-3 py-1.5 rounded-full text-xs font-medium text-white flex items-center gap-1.5 hover:border-white/30"
          >
            <FolderPlus className="w-3.5 h-3.5" />
            <span>{section === 'status' ? t.createList : t.createCollection}</span>
          </button>
        </div>
      </div>

      {adding && (
        <form onSubmit={handleCreate} className="glass-card rounded-2xl p-3 mb-4 flex gap-2 max-w-md">
          <input
            value={newName}
            onChange={(e) => setNewName(e.target.value)}
            placeholder={section === 'status' ? t.createList : t.createCollection}
            className="flex-1 bg-transparent text-sm text-white placeholder-zinc-500 outline-none px-2"
          />
          <button type="submit" className="px-4 py-1.5 rounded-xl bg-white text-black text-xs font-bold flex items-center gap-1">
            <Plus className="w-3.5 h-3.5" />
            <span>{t.save}</span>
          </button>
        </form>
      )}

      {/* Sub-tabs */}
      <div className="flex gap-2 overflow-x-auto no-scrollbar pb-2">
        {(section === 'status' ? library.status_lists : library.collections).map((l) => {
          const active = section === 'status' ? activeListId === l.id : activeColId === l.id;
          return (
            <button
              key={l.id}
              onClick={() => (section === 'status' ? setActiveListId(l.id) : setActiveColId(l.id))}
              className={`px-3.5 py-2 rounded-xl text-xs font-semibold shrink-0 flex items-center gap-2 transition ${
                active ? 'bg-white text-black' : 'glass-card text-zinc-300 hover:text-white'
              }`}
            >
              <span>{l.name}</span>
              <span className={`px-1.5 py-0.5 rounded-full text-[10px] ${active ? 'bg-black/15 text-black' : 'bg-white/10 text-zinc-400'}`}>
                {l.items.length}
              </span>
            </button>
          );
        })}
      </div>

      {items.length > 0 ? (
        <div className="mt-5 grid grid-cols-2 sm:grid-cols-4 md:grid-cols-5 lg:grid-cols-6 gap-3.5 sm:gap-4">
          {items.map((item) => (
            <MediaCard key={item.anilist_id} item={item} onClick={openDetails} />
          ))}
        </div>
      ) : (
        <div className="glass-card rounded-3xl p-12 text-center mt-6 text-zinc-500 text-sm">
          {lang === 'ar' ? 'هذه القائمة فارغة حالياً.' : 'This list is currently empty.'}
        </div>
      )}
    </div>
  );
};
