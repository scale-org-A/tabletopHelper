import { useRef, useState } from 'react';
import Button from '../ui/Button';
import TokenAvatar from '../token/TokenAvatar';
import TokenCropper from '../token/TokenCropper';
import { apiErrorMessage } from '../../api/errors';
import { creatureIconUrl } from '../../map/tokenIcons';
import { useImageUrl } from '../../map/useImageUrl';
import { useChangeMonsterImage, useMonsterImages } from '../../queries/maps';
import type { Encounter } from '../../types/encounter';
import type { MonsterImage } from '../../types/map';
import { getMonsterColour } from '../../utils/classColours';

/**
 * The DM's pictures for the bestiary monsters in the encounter (D246): each shows on every token of that monster in the
 * campaign's encounters, players' maps included, in place of its creature type's icon. A picture is cropped to a
 * circle in the browser, as a character's token image is.
 */
export default function MonsterImagesSection({ encounter }: { encounter: Encounter }) {
  const monsterIds = encounter.participants
    .filter(p => p.participantType !== 'PLAYER' && p.monsterId)
    .map(p => p.monsterId as string);
  const monsters = useMonsterImages(encounter.id, monsterIds);
  const change = useChangeMonsterImage(encounter.id, encounter.campaignId);
  const [failed, setFailed] = useState<{ monsterId: string; message: string } | null>(null);

  if (monsterIds.length === 0) return null;

  const changeImage = (monsterId: string, image: Blob | null) => {
    setFailed(null);
    change.mutate({ monsterId, image }, {
      onError: err => setFailed({ monsterId, message: apiErrorMessage(err) }),
    });
  };

  return (
    <section aria-labelledby="monster-images-heading">
      <h3 id="monster-images-heading"
        className="font-heading text-[13px] font-semibold tracking-[0.1em] uppercase text-muted mb-2">
        Monster images
      </h3>
      {monsters.isError && (
        <p role="alert" className="font-body text-[14px] font-semibold text-debuff">{apiErrorMessage(monsters.error)}</p>
      )}
      <ul className="space-y-2">
        {(monsters.data ?? []).map(monster => (
          <MonsterImageRow key={monster.monsterId} monster={monster}
            busy={change.isPending && change.variables?.monsterId === monster.monsterId}
            error={failed?.monsterId === monster.monsterId ? failed.message : undefined}
            onImage={image => changeImage(monster.monsterId, image)} />
        ))}
      </ul>
    </section>
  );
}

interface MonsterImageRowProps {
  monster: MonsterImage;
  busy: boolean;
  error?: string;
  /** A cropped picture chosen, or null to remove the picture. */
  onImage: (image: Blob | null) => void;
}

function MonsterImageRow({ monster, busy, error, onImage }: MonsterImageRowProps) {
  const inputRef = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  const imageSrc = useImageUrl(monster.imageUrl);
  const hasImage = Boolean(monster.imageUrl);
  const name = monster.monsterName;

  return (
    <li className="flex items-start gap-2">
      <TokenAvatar size={40} imageSrc={imageSrc} loading={hasImage && !imageSrc} characterClass={null}
        iconUrl={creatureIconUrl(monster.creatureType ?? null)} colour={getMonsterColour()}
        label={hasImage ? `${name}'s picture` : `${name}'s default token`} />
      <div className="min-w-0 space-y-1">
        <p className="font-body text-[15px] font-semibold text-ink truncate">
          {name}
          {monster.source && <span className="text-[13px] font-normal text-faint"> · {monster.source}</span>}
        </p>
        <p className="font-body text-[13px] text-muted">Applies to every {name} in the campaign.</p>
        <div className="flex flex-wrap gap-1">
          <input ref={inputRef} type="file" accept="image/png,image/jpeg,image/webp" className="sr-only" tabIndex={-1}
            aria-label={`${hasImage ? 'Change' : 'Set'} the image of every ${name}`}
            onChange={event => {
              const chosen = event.target.files?.[0] ?? null;
              event.target.value = '';
              if (chosen) setFile(chosen);
            }} />
          <Button size="sm" variant="secondary" loading={busy} onClick={() => inputRef.current?.click()}
            aria-label={`${hasImage ? 'Change' : 'Set'} image for every ${name}`}>
            {hasImage ? 'Change image' : 'Set image'}
          </Button>
          {hasImage && (
            <Button size="sm" variant="ghost" disabled={busy} onClick={() => onImage(null)}
              aria-label={`Remove image from every ${name}`}>
              Remove image
            </Button>
          )}
        </div>
        {error && <p role="alert" className="font-body text-[13px] font-semibold text-debuff">{error}</p>}
      </div>
      {file && (
        <TokenCropper file={file} onCancel={() => setFile(null)}
          onCrop={image => {
            setFile(null);
            onImage(image);
          }} />
      )}
    </li>
  );
}
