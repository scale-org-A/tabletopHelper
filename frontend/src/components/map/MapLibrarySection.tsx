import { useState, type KeyboardEvent } from 'react';
import Button from '../ui/Button';
import Input, { Select } from '../ui/Input';
import { apiErrorMessage } from '../../api/errors';
import { useMapLibrary, useMapLibraryChange } from '../../queries/maps';
import type { MapSettings, SavedMap } from '../../types/map';

/** The longest name a saved map may have, as the server allows. */
export const SAVED_MAP_NAME_MAX = 80;

interface MapLibrarySectionProps {
  campaignId: string;
  /** The settings as the form has them now, to save. */
  settings: () => MapSettings;
  /** A saved map chosen, whose settings fill the form. */
  onPick: (saved: SavedMap) => void;
}

/** Enter in a field of this section acts on it, not on the map form around it. */
function onEnter(action: () => void) {
  return (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key === 'Enter') {
      event.preventDefault();
      action();
    }
  };
}

/**
 * The campaign's map library in the map settings (D246): the DM fills the form from a saved map, saves the form's
 * settings under a name, and renames or deletes saved maps. A map set up from one takes a copy of its settings, so
 * changing the library later changes no encounter. Only the DM sees it.
 */
export default function MapLibrarySection({ campaignId, settings, onPick }: MapLibrarySectionProps) {
  const library = useMapLibrary(campaignId);
  const { save, rename, remove } = useMapLibraryChange(campaignId);
  const [name, setName] = useState('');
  const [status, setStatus] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [renaming, setRenaming] = useState<{ id: string; name: string } | null>(null);
  const [deleting, setDeleting] = useState<string | null>(null);
  // The saved map chosen to fill the form from, applied with its button rather than as the choice changes, since some
  // browsers change a select's value on every arrow key (review 25 L9)
  const [chosenId, setChosenId] = useState('');
  const saved = library.data ?? [];

  const fail = (err: unknown) => setError(apiErrorMessage(err));

  const saveSettings = () => {
    setError(null);
    setStatus(null);
    if (!name.trim()) {
      setError('Give the map a name to save it');
      return;
    }
    save.mutate({ name: name.trim(), settings: settings() }, {
      onSuccess: map => {
        setStatus(`Saved as ${map.name}.`);
        setName('');
      },
      onError: fail,
    });
  };

  const pick = (id: string) => {
    const chosen = saved.find(map => map.id === id);
    if (!chosen) return;
    setError(null);
    onPick(chosen);
    setStatus(`Filled from ${chosen.name}. Save the map to use it; changing the library later won't change it.`);
  };

  const submitRename = () => {
    if (!renaming) return;
    setError(null);
    rename.mutate({ id: renaming.id, name: renaming.name.trim() }, {
      onSuccess: map => {
        setRenaming(null);
        setStatus(`Renamed to ${map.name}.`);
      },
      onError: fail,
    });
  };

  const confirmDelete = (map: SavedMap) => {
    setError(null);
    remove.mutate(map.id, {
      onSuccess: () => {
        setDeleting(null);
        setStatus(`Deleted ${map.name}.`);
      },
      onError: fail,
    });
  };

  return (
    <fieldset className="space-y-3">
      <legend className="font-heading text-[14px] font-semibold tracking-[0.08em] uppercase text-muted">Map library</legend>
      {library.isError && <p role="alert" className="font-body text-[14px] font-semibold text-debuff">{apiErrorMessage(library.error)}</p>}
      {library.isSuccess && saved.length === 0 && (
        <p className="font-body text-[14px] text-muted">No saved maps yet. Save these settings to reuse them in other encounters.</p>
      )}
      {saved.length > 0 && (
        <div className="flex flex-wrap items-end gap-2">
          <Select label="Start from a saved map" className="flex-1 min-w-48" value={chosenId}
            onChange={event => setChosenId(event.target.value)}>
            <option value="">Choose a saved map…</option>
            {saved.map(map => <option key={map.id} value={map.id}>{map.name}</option>)}
          </Select>
          <Button variant="secondary" disabled={!chosenId} onClick={() => { pick(chosenId); setChosenId(''); }}>
            Fill the form
          </Button>
        </div>
      )}

      <div className="flex flex-wrap items-end gap-2">
        <Input label="Save these settings as" placeholder="A name, such as Goblin Cave" value={name}
          maxLength={SAVED_MAP_NAME_MAX} className="flex-1 min-w-48"
          onChange={event => setName(event.target.value)} onKeyDown={onEnter(saveSettings)} />
        <Button variant="secondary" loading={save.isPending} onClick={saveSettings}>Save to library</Button>
      </div>

      {saved.length > 0 && (
        <details>
          <summary className="cursor-pointer min-h-11 flex items-center font-body text-[15px] font-semibold text-ink">
            Manage saved maps ({saved.length})
          </summary>
          <ul className="space-y-1 mt-1" aria-label="Saved maps">
            {saved.map(map => (
              <li key={map.id} className="flex flex-wrap items-center gap-2 min-h-11">
                {renaming?.id === map.id ? (
                  <>
                    <Input label={`New name for ${map.name}`} hideLabel value={renaming.name} maxLength={SAVED_MAP_NAME_MAX}
                      className="flex-1 min-w-40" autoFocus
                      onChange={event => setRenaming({ id: map.id, name: event.target.value })}
                      onKeyDown={onEnter(submitRename)} />
                    <Button size="sm" loading={rename.isPending} disabled={!renaming.name.trim()} onClick={submitRename}>
                      Save name
                    </Button>
                    <Button size="sm" variant="ghost" onClick={() => setRenaming(null)}>Cancel</Button>
                  </>
                ) : deleting === map.id ? (
                  <>
                    <span className="flex-1 font-body text-[15px] text-ink">
                      Delete {map.name}? Maps already set up from it stay as they are.
                    </span>
                    <Button size="sm" variant="danger" loading={remove.isPending} onClick={() => confirmDelete(map)}
                      aria-label={`Yes, delete ${map.name}`}>
                      Delete
                    </Button>
                    <Button size="sm" variant="ghost" onClick={() => setDeleting(null)}>Keep it</Button>
                  </>
                ) : (
                  <>
                    <span className="flex-1 min-w-0 truncate font-body text-[15px] text-ink">{map.name}</span>
                    <Button size="sm" variant="ghost" aria-label={`Rename ${map.name}`}
                      onClick={() => { setDeleting(null); setRenaming({ id: map.id, name: map.name }); }}>
                      Rename
                    </Button>
                    <Button size="sm" variant="ghost" aria-label={`Delete ${map.name}`}
                      onClick={() => { setRenaming(null); setDeleting(map.id); }}>
                      Delete
                    </Button>
                  </>
                )}
              </li>
            ))}
          </ul>
        </details>
      )}

      {status && <p role="status" className="font-body text-[14px] text-muted">{status}</p>}
      {error && <p role="alert" className="font-body text-[14px] font-semibold text-debuff">{error}</p>}
    </fieldset>
  );
}
