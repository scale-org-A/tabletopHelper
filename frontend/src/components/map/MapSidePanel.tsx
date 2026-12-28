import { useState } from 'react';
import Button from '../ui/Button';
import Input from '../ui/Input';
import { encounterApi } from '../../api/encounterApi';
import { apiErrorMessage } from '../../api/errors';
import { useMonsterSearch } from '../../queries/monsters';
import type { Encounter, EncounterParticipant } from '../../types/encounter';
import type { MapToken } from '../../types/map';
import { tokenFace } from '../../map/tokenFace';
import { monsterDetails, monsterLabel } from '../../utils/monsterLabels';
import { PARTICIPANT_DRAG_TYPE } from './dragTypes';
import MonsterImagesSection from './MonsterImagesSection';

interface MapSidePanelProps {
  encounter: Encounter;
  tokens: MapToken[];
  armedId: string | null;
  onArm: (participantId: string | null) => void;
  onRemove: (participantId: string) => void;
  /** What the grid's cells are called: square or hex. */
  cellWord: string;
}

/**
 * The colour of a creature's token, as the map fills it (tokenFace): a class's colour, the party's for a companion or
 * summon, or the monsters' (review 25); for one not on the map yet, as its token will be.
 */
function Swatch({ participant, token }: { participant: EncounterParticipant; token?: MapToken }) {
  const { fill } = tokenFace(token ?? { participantId: participant.id, x: 0, y: 0, size: 'MEDIUM' }, participant);
  return <span aria-hidden data-colour={fill} className="inline-block size-3 rounded-full shrink-0" style={{ background: fill }} />;
}

/**
 * The DM's side of the Battle Map (D246): who isn't on the map yet, to drag onto it or tap and then tap a cell; who
 * is, to take off it; the pictures of the encounter's monsters, each for every token of that monster in the campaign;
 * and monsters from the bestiary to add, hidden from players if the DM likes, before or during the fight. A monster
 * added mid-fight rolls its own initiative (D246, as summons do).
 */
export default function MapSidePanel({ encounter, tokens, armedId, onArm, onRemove, cellWord }: MapSidePanelProps) {
  const placed = new Set(tokens.map(t => t.participantId));
  const unplaced = encounter.participants.filter(p => !placed.has(p.id));
  const onMap = encounter.participants.filter(p => placed.has(p.id));

  return (
    <aside className="space-y-4" aria-label="Map tokens">
      <section>
        <h3 className="font-heading text-[13px] font-semibold tracking-[0.1em] uppercase text-muted mb-2">Not on the map</h3>
        {unplaced.length === 0 && <p className="font-body text-[14px] text-muted">Everyone is on the map.</p>}
        {/* Above the list, where it shows however long the list is */}
        {armedId && unplaced.some(p => p.id === armedId) && (
          <p role="status" className="mb-2 font-body text-[14px] text-muted">Tap a {cellWord} on the map to place them.</p>
        )}
        <ul className="space-y-1">
          {unplaced.map(p => (
            <li key={p.id} draggable
              onDragStart={event => { event.dataTransfer.setData(PARTICIPANT_DRAG_TYPE, p.id); event.dataTransfer.effectAllowed = 'move'; }}>
              <button type="button" aria-pressed={armedId === p.id}
                onClick={() => onArm(armedId === p.id ? null : p.id)}
                className={`w-full flex items-center gap-2 min-h-11 px-2 text-left font-body text-[15px] font-semibold border cursor-grab
                  ${armedId === p.id ? 'border-ink bg-page-alt text-ink' : 'border-transparent hover:bg-page-alt text-ink'}`}>
                <Swatch participant={p} />
                <span className="truncate">{p.displayName}</span>
                {p.isVisibleToPlayers === false && <span className="ml-auto text-[13px] text-muted">hidden</span>}
              </button>
            </li>
          ))}
        </ul>
      </section>

      {onMap.length > 0 && (
        <section>
          <h3 className="font-heading text-[13px] font-semibold tracking-[0.1em] uppercase text-muted mb-2">On the map</h3>
          <ul className="space-y-1">
            {onMap.map(p => (
              <li key={p.id} className="flex items-center gap-2 min-h-11 px-2 font-body text-[15px] text-ink">
                <Swatch participant={p} token={tokens.find(t => t.participantId === p.id)} />
                <span className="truncate">{p.displayName}</span>
                <button type="button" onClick={() => onRemove(p.id)}
                  className="ml-auto min-h-11 px-2 text-[14px] font-semibold text-muted hover:text-debuff"
                  aria-label={`Take ${p.displayName} off the map`}>Take off</button>
              </li>
            ))}
          </ul>
        </section>
      )}

      <MonsterImagesSection encounter={encounter} />

      {(encounter.status === 'ACTIVE' || encounter.status === 'PREPARING') && <AddMonster encounterId={encounter.id} />}
      {encounter.status === 'PAUSED' && (
        <p className="font-body text-[14px] text-muted">Resume the encounter to add monsters.</p>
      )}
    </aside>
  );
}

/** Adds monsters from the bestiary; mid-fight they roll initiative and take their turn in the order. */
function AddMonster({ encounterId }: { encounterId: string }) {
  const [name, setName] = useState('');
  const [quantity, setQuantity] = useState('1');
  const [hidden, setHidden] = useState(false);
  const [adding, setAdding] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const search = useMonsterSearch(name.trim());

  async function add(monster: { id: string; name: string }) {
    // Sent as typed: the server refuses more than it allows rather than adding fewer quietly (D229)
    if (!/^\s*\d+\s*$/.test(quantity) || Number(quantity) < 1) {
      setError('How many must be a whole number, 1 or more');
      return;
    }
    setAdding(monster.id);
    setError(null);
    try {
      await encounterApi.addParticipant(encounterId, {
        participantType: 'MONSTER',
        monsterId: monster.id,
        displayName: monster.name,
        quantity: Number(quantity),
        hidden,
      });
      setName('');
    } catch (err) {
      setError(apiErrorMessage(err));
    } finally {
      setAdding(null);
    }
  }

  return (
    <section>
      <h3 className="font-heading text-[13px] font-semibold tracking-[0.1em] uppercase text-muted mb-2">Add monsters</h3>
      <div className="flex gap-2">
        <Input label="Search the bestiary" hideLabel placeholder="Search the bestiary" value={name}
          onChange={event => setName(event.target.value)} className="flex-1" />
        <Input label="How many" hideLabel type="number" min={1} value={quantity}
          onChange={event => setQuantity(event.target.value)} className="w-16" />
      </div>
      <label className="flex items-center gap-2 min-h-11 font-body text-[15px] text-ink">
        <input type="checkbox" checked={hidden} onChange={event => setHidden(event.target.checked)} className="size-4" />
        Hidden from players
      </label>
      {name.trim() && (
        <ul className="space-y-1 max-h-56 overflow-y-auto" aria-label="Bestiary results">
          {/* Each with its CR and source, which tell apart monsters of the same name from different books */}
          {(search.data ?? []).map(monster => (
            <li key={monster.id}>
              <Button variant="ghost" className="w-full justify-start min-h-11 text-left" loading={adding === monster.id}
                disabled={adding !== null} onClick={() => void add(monster)} aria-label={`Add ${monsterLabel(monster)}`}>
                <span className="min-w-0">
                  Add {monster.name}
                  {monsterDetails(monster).length > 0 && (
                    <span className="text-[13px] font-normal text-faint whitespace-nowrap"> · {monsterDetails(monster).join(' · ')}</span>
                  )}
                </span>
              </Button>
            </li>
          ))}
        </ul>
      )}
      {error && <p role="alert" className="mt-2 font-body text-[14px] font-semibold text-debuff">{error}</p>}
    </section>
  );
}
