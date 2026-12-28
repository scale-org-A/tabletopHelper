import { describe, expect, it, vi, beforeEach } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { render, setupAuthToken } from '../../../test/test-utils';
import { server } from '../../../test/mocks/server';
import { makeMockCharacter } from '../../../test/mocks/handlers';
import type { PlayerCharacter } from '../../../types/character';
import JournalTab from './JournalTab';

// The cropper draws on a canvas jsdom doesn't have; here it hands on a cropped WebP at once
vi.mock('../../../components/token/TokenCropper', () => ({
  default: ({ onCrop }: { onCrop: (image: Blob) => void }) => (
    <button type="button" onClick={() => onCrop(new File(['webp'], 'crop', { type: 'image/webp' }))}>Use image</button>
  ),
}));

const HASH = 'a'.repeat(64);
const character = (fields: Partial<PlayerCharacter> = {}) =>
  ({ ...makeMockCharacter('char-1', 'Aria', 'Wizard', 3), ...fields }) as PlayerCharacter;
const runCommand = async <T,>(command: Promise<T>) => { await command; return true; };

describe('TokenSection', () => {
  beforeEach(() => {
    setupAuthToken();
  });

  it("uploads the cropped image as the character's token image", async () => {
    let sent = '';
    server.use(http.put('/api/characters/:id/token-image', async ({ request }) => {
      sent = `${request.headers.get('Content-Type')} ${await request.text()}`;
      return HttpResponse.json({ ...makeMockCharacter('char-1', 'Aria', 'Wizard', 3), tokenImageUrl: `/api/images/${HASH}` });
    }), http.get(`/api/images/${HASH}`, () => new HttpResponse(new Blob(['webp'], { type: 'image/webp' }))));
    const user = userEvent.setup();
    render(<JournalTab char={character()} runCommand={runCommand} />);

    expect(screen.getByRole('heading', { name: 'Battle map token' })).toBeInTheDocument();
    expect(screen.getByRole('img', { name: "Aria's default token" })).toBeInTheDocument();
    await user.upload(screen.getByLabelText('Upload token image'), new File(['png'], 'aria.png', { type: 'image/png' }));
    await user.click(screen.getByRole('button', { name: 'Use image' }));

    // Sent as a multipart form, the WebP in its "file" part
    await waitFor(() => expect(sent).toMatch(/^multipart\/form-data; boundary=/));
    expect(sent).toContain('name="file"');
    expect(sent).toContain('Content-Type: image/webp');
  });

  it('removes the token image', async () => {
    let removed = false;
    server.use(
      http.delete('/api/characters/:id/token-image', () => {
        removed = true;
        return HttpResponse.json(makeMockCharacter('char-1', 'Aria', 'Wizard', 3));
      }),
      http.get(`/api/images/${HASH}`, () => new HttpResponse(new Blob(['webp'], { type: 'image/webp' }))),
    );
    const user = userEvent.setup();
    render(<JournalTab char={character({ tokenImageUrl: `/api/images/${HASH}` })} runCommand={runCommand} />);

    await user.click(screen.getByRole('button', { name: 'Remove image' }));

    await waitFor(() => expect(removed).toBe(true));
  });
});
