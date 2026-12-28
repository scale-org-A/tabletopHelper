import Modal from '../ui/Modal';
import Spinner from '../ui/Spinner';
import { EncounterProvider } from '../../context/EncounterContext';
import { useLiveEncounter } from '../../context/liveEncounter';
import BattleMapPanel from './BattleMapPanel';

/**
 * An encounter's whole Battle Map, opened from the encounter builder (D246): the DM sets it up and places tokens
 * before the fight starts, over the same live connection the session page uses.
 */
export default function BattleMapModal({ encounterId, encounterName, onClose }:
  { encounterId: string; encounterName: string; onClose: () => void }) {
  return (
    <Modal title="Battle map" subtitle={encounterName} onClose={onClose} size="full">
      <EncounterProvider encounterId={encounterId} view="dm" withMap>
        <LoadedMap />
      </EncounterProvider>
    </Modal>
  );
}

// The panel shows nothing until the encounter has loaded, so this shows why
function LoadedMap() {
  const { encounter, error } = useLiveEncounter();
  if (!encounter) {
    return error
      ? <p role="alert" className="font-body text-[15px] font-semibold text-debuff">{error}</p>
      : <div className="py-6"><Spinner label="Loading the encounter" /></div>;
  }
  return <BattleMapPanel />;
}
