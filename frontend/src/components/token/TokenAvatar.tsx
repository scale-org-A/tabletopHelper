import { classIconUrl } from '../../map/tokenIcons';
import { getClassColour } from '../../utils/classColours';

export interface TokenAvatarProps {
  /** A usable address of the token image: a blob URL, or null for the default token. */
  imageSrc: string | null;
  /** The character's main class, whose icon and colour the default token shows. */
  characterClass: string | null;
  /** What the picture is of, for screen readers. */
  label: string;
  /** Its width and height in CSS pixels. */
  size?: number;
  /** A token image still loading: the circle shows empty rather than the default icon. */
  loading?: boolean;
  /** The default token's icon and colour for a creature that isn't a character, such as a monster's type's. */
  iconUrl?: string;
  colour?: string;
}

/**
 * A token as the Battle Map shows it (D246): its image in a circle, or a character's main class's icon on the class's
 * colour, or the icon and colour given, as a monster's type's.
 */
export default function TokenAvatar({
  imageSrc, characterClass, label, size = 72, loading = false, iconUrl, colour: givenColour,
}: TokenAvatarProps) {
  const colour = givenColour ?? getClassColour(characterClass);
  return (
    <div role="img" aria-label={label}
      className="relative shrink-0 rounded-full overflow-hidden border-[3px] flex items-center justify-center"
      style={{ width: size, height: size, backgroundColor: colour, borderColor: colour }}>
      {imageSrc
        ? <img src={imageSrc} alt="" className="w-full h-full object-cover" />
        : !loading && <img src={iconUrl ?? classIconUrl(characterClass)} alt="" className="w-[62%] h-[62%]" />}
    </div>
  );
}
