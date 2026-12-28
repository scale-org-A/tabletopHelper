import { useClearTokenImage, useSetTokenImage } from '../../../queries/characters';
import { useImageUrl } from '../../../map/useImageUrl';
import TokenImageField from '../../../components/token/TokenImageField';
import { mainClass } from '../../../utils/mainClass';
import type { PlayerCharacter } from '../../../types/character';
import type { RunCommand } from './types';

/**
 * The character's token on the Battle Map (D246): its owner uploads, replaces or removes its token image, cropped and
 * shrunk in the browser; without one the token is its main class's icon on the class's colour.
 */
export default function TokenSection({ char, runCommand }: { char: PlayerCharacter; runCommand: RunCommand }) {
  const setImage = useSetTokenImage();
  const clearImage = useClearTokenImage();
  const imageSrc = useImageUrl(char.tokenImageUrl);

  return (
    <section aria-labelledby="token-heading" className="bg-card border border-rule p-4">
      <h3 id="token-heading" className="font-heading text-[12px] font-semibold tracking-[0.1em] uppercase text-faint mb-3">
        Battle map token
      </h3>
      <TokenImageField name={char.name} imageSrc={char.tokenImageUrl ? imageSrc : null}
        hasImage={!!char.tokenImageUrl}
        characterClass={mainClass(char)} busy={setImage.isPending || clearImage.isPending}
        onImage={image => void runCommand(setImage.mutateAsync({ characterId: char.id, image }), 'Token image saved')}
        onRemove={() => void runCommand(clearImage.mutateAsync({ characterId: char.id }), 'Token image removed')} />
    </section>
  );
}
