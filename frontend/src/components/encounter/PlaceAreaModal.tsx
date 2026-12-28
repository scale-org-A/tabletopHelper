import { useMemo, useState } from 'react';
import { MapPin } from 'lucide-react';
import { apiErrorMessage } from '../../api/errors';
import { useEncounterAction } from '../../queries/encounters';
import { useLiveEncounter } from '../../context/liveEncounter';
import { useMapOnly } from '../../map/mapStore';
import { mapBoard, type TargetVerdict } from '../../map/targetEligibility';
import { useAreaTargets } from '../../map/useAreaTargets';
import { lastingTargeting } from '../../map/lastingAreas';
import type { AreaPlacement } from '../../types/combat';
import type { EncounterParticipant, SpellEffect } from '../../types/encounter';
import PickMap from '../map/PickMap';
import Modal from '../ui/Modal';
import Button from '../ui/Button';

const NO_VERDICTS: ReadonlyMap<string, TargetVerdict> = new Map();
const NOBODY: readonly string[] = [];
const IGNORE = () => {};

/**
 * The DM's placement of a lasting Spell Effect's area on the Battle Map (D246, phase 5), outside the spell's own use:
 * an area cast before the map was opened or put in the wrong place, or Flaming Sphere's, whose cast names no area. It
 * costs nothing and nothing is applied: a creature the area now covers is prompted at its next turn's start or end, as
 * an area moved onto a creature doesn't count as the creature entering it (Sage Advice Compendium).
 */
export default function PlaceAreaModal({ caster, effect, participants, onClose }: {
  caster: EncounterParticipant;
  effect: SpellEffect;
  participants: EncounterParticipant[];
  onClose: () => void;
}) {
  const actions = useEncounterAction();
  const { mapStore } = useLiveEncounter();
  const map = useMapOnly(mapStore);
  const board = useMemo(() => mapBoard(map), [map]);
  const [placement, setPlacement] = useState<AreaPlacement | null>(effect.area?.placement ?? null);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const targeting = useMemo(() => (effect.area ? lastingTargeting(effect.area) : null), [effect.area]);
  const area = useAreaTargets({
    actor: caster, participants, targeting, board, isDm: true, enabled: !!board && !!effect.area, placement,
    onPlacement: setPlacement, onTargets: IGNORE,
  });

  async function save() {
    if (!placement) return;
    setSaving(true);
    try {
      await actions.setSpellEffectArea({ participantId: caster.id, effectId: effect.id, placement });
      onClose();
    } catch (err: unknown) {
      setError(apiErrorMessage(err));
    } finally {
      setSaving(false);
    }
  }

  return (
    <Modal title={<><MapPin className="w-5 h-5 text-cls-warlock" />Place {effect.spell}</>}
      subtitle={caster.displayName} size="lg" onClose={onClose}>
      <div className="space-y-3">
        {!board && <p className="font-body text-[15px] text-muted">Open a battle map first.</p>}
        {board && (
          <PickMap actorId={caster.id} targeting={targeting} participants={participants} verdicts={NO_VERDICTS}
            selected={NOBODY} onTap={IGNORE} area={area} isDm movingEffectId={effect.id} />
        )}
        {error && <p role="alert" className="font-body text-[15px] font-semibold text-debuff">{error}</p>}
        <div className="flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose}>Cancel</Button>
          <Button onClick={() => void save()} disabled={!placement || saving}>{saving ? 'Placing...' : 'Place it'}</Button>
        </div>
      </div>
    </Modal>
  );
}
