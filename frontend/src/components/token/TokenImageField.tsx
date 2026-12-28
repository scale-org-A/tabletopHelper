import { useId, useRef, useState } from 'react';
import Button from '../ui/Button';
import TokenAvatar from './TokenAvatar';
import TokenCropper from './TokenCropper';

export interface TokenImageFieldProps {
  /** The character's name, for the preview's description. */
  name: string;
  /** A usable address of the current token image, or null for the default token or while it loads. */
  imageSrc: string | null;
  /** Whether the character has a token image, shown or still loading; by default, whether there is an address. */
  hasImage?: boolean;
  characterClass: string | null;
  /** A cropped image chosen; it may save, and `busy` is then set until it has. */
  onImage: (image: Blob) => void;
  /** The image removed, for the default token again. */
  onRemove: () => void;
  busy?: boolean;
  error?: string;
}

/**
 * A character's token image (D246): a preview of the token as the Battle Map shows it, a button to choose a picture,
 * which opens the cropper, and one to remove the image. Without one, the token is the main class's icon on its colour.
 */
export default function TokenImageField({
  name, imageSrc, hasImage = imageSrc !== null, characterClass, onImage, onRemove, busy = false, error,
}: TokenImageFieldProps) {
  const inputRef = useRef<HTMLInputElement>(null);
  const inputId = useId();
  const [file, setFile] = useState<File | null>(null);

  return (
    <div className="flex items-center gap-4">
      <TokenAvatar imageSrc={imageSrc} loading={hasImage && !imageSrc} characterClass={characterClass}
        label={hasImage ? `${name || 'The character'}'s token image` : `${name || 'The character'}'s default token`} />
      <div className="space-y-2 min-w-0">
        <p className="font-body text-[13px] font-semibold text-muted">
          {hasImage
            ? 'Your picture shows on the battle map.'
            : 'Without a picture, the battle map shows your class icon.'}
        </p>
        <div className="flex flex-wrap gap-2">
          <input ref={inputRef} id={inputId} type="file" accept="image/png,image/jpeg,image/webp" className="sr-only"
            aria-label={hasImage ? 'Replace token image' : 'Upload token image'} tabIndex={-1}
            onChange={event => {
              const chosen = event.target.files?.[0] ?? null;
              event.target.value = '';
              if (chosen) setFile(chosen);
            }} />
          <Button size="sm" variant="secondary" onClick={() => inputRef.current?.click()} loading={busy}>
            {hasImage ? 'Replace image' : 'Upload image'}
          </Button>
          {hasImage && (
            <Button size="sm" variant="ghost" onClick={onRemove} disabled={busy}>Remove image</Button>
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
    </div>
  );
}
