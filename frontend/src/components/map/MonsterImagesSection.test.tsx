import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { render, setupAuthToken } from '../../test/test-utils';
import { server } from '../../test/mocks/server';
import { makeMockEncounter, makeMockParticipant } from '../../test/mocks/handlers';
import type { MonsterImage } from '../../types/map';
import MonsterImagesSection from './MonsterImagesSection';

// jsdom loads no pictures and draws nothing: a picture "loads" as 400 × 300, and the canvas records nothing
class LoadingImage {
  naturalWidth = 400;
  naturalHeight = 300;
  width = 400;
  height = 300;
  onload: (() => void) | null = null;
  onerror: (() => void) | null = null;
  set src(_value: string) {
    setTimeout(() => this.onload?.(), 0);
  }
}

const context = {
  save: vi.fn(), restore: vi.fn(), beginPath: vi.fn(), arc: vi.fn(), closePath: vi.fn(), clip: vi.fn(),
  drawImage: vi.fn(), clearRect: vi.fn(), stroke: vi.fn(), globalAlpha: 1, lineWidth: 1, strokeStyle: '',
  imageSmoothingEnabled: false, imageSmoothingQuality: 'low', fillStyle: '',
};

const goblin = (imageUrl: string | null = null): MonsterImage => ({
  monsterId: 'mon-001', monsterName: 'Goblin', source: 'MM', creatureType: 'HUMANOID', imageUrl,
});

const encounter = makeMockEncounter({
  participants: [
    makeMockParticipant('p-aria', 'Aria', 'PLAYER'),
    makeMockParticipant('p-gob1', 'Goblin 1', 'MONSTER'),
    makeMockParticipant('p-gob2', 'Goblin 2', 'MONSTER'),
  ],
});

describe('MonsterImagesSection (D246)', () => {
  beforeEach(() => {
    setupAuthToken();
    vi.stubGlobal('Image', LoadingImage);
    URL.createObjectURL = vi.fn(() => 'blob:picture');
    URL.revokeObjectURL = vi.fn();
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(context as never);
    vi.spyOn(HTMLCanvasElement.prototype, 'toBlob')
      .mockImplementation(callback => callback(new Blob(['webp'], { type: 'image/webp' })));
    server.use(http.get('/api/images/:sha256', () =>
      new HttpResponse(new Blob(['webp']), { headers: { 'Content-Type': 'image/webp' } })));
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("lists the encounter's monsters once each, says a picture is for every one in the campaign, and sets one through "
    + 'the cropper', async () => {
    let listed: MonsterImage[] = [goblin()];
    let uploaded = '';
    let path = '';
    server.use(
      http.get('/api/encounters/:id/map/monster-images', () => HttpResponse.json(listed)),
      http.put('/api/campaigns/:campaignId/monster-images/:monsterId', async ({ request, params }) => {
        path = `${params.campaignId}/${params.monsterId}`;
        uploaded = `${request.headers.get('Content-Type')} ${await request.text()}`;
        listed = [goblin('/api/images/goblin')];
        return HttpResponse.json(listed[0]);
      }),
    );
    const user = userEvent.setup();
    render(<MonsterImagesSection encounter={encounter} />);

    expect(await screen.findByText('Applies to every Goblin in the campaign.')).toBeInTheDocument();
    expect(screen.getAllByRole('listitem')).toHaveLength(1);
    expect(screen.getByRole('img', { name: "Goblin's default token" })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Remove image/ })).not.toBeInTheDocument();

    await user.upload(screen.getByLabelText('Set the image of every Goblin'),
      new File(['png'], 'goblin.png', { type: 'image/png' }));
    await screen.findByRole('dialog', { name: 'Crop token image' });
    await waitFor(() => expect(screen.getByRole('button', { name: 'Use image' })).toBeEnabled());
    await user.click(screen.getByRole('button', { name: 'Use image' }));

    expect(await screen.findByRole('button', { name: 'Change image for every Goblin' })).toBeInTheDocument();
    expect(path).toBe('camp-001/mon-001');
    expect(uploaded).toMatch(/^multipart\/form-data; boundary=/);
    expect(uploaded).toContain('name="file"');
    expect(uploaded).toContain('Content-Type: image/webp');
    expect(await screen.findByRole('img', { name: "Goblin's picture" })).toBeInTheDocument();
  });

  it('removes a picture, and says why when the server refuses', async () => {
    let removed = 0;
    server.use(
      http.get('/api/encounters/:id/map/monster-images', () => HttpResponse.json([goblin('/api/images/goblin')])),
      http.delete('/api/campaigns/:campaignId/monster-images/:monsterId', () => {
        removed += 1;
        return HttpResponse.json({ error: 'Only the DM can perform this action' }, { status: 403 });
      }),
    );
    const user = userEvent.setup();
    render(<MonsterImagesSection encounter={encounter} />);

    await user.click(await screen.findByRole('button', { name: 'Remove image from every Goblin' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Only the DM can perform this action');
    expect(removed).toBe(1);
  });

  it('shows nothing, and asks nothing, for an encounter without monsters', () => {
    let asked = false;
    server.use(http.get('/api/encounters/:id/map/monster-images', () => {
      asked = true;
      return HttpResponse.json([]);
    }));
    render(<MonsterImagesSection encounter={makeMockEncounter({
      participants: [makeMockParticipant('p-aria', 'Aria', 'PLAYER')],
    })} />);

    expect(screen.queryByRole('heading', { name: 'Monster images' })).not.toBeInTheDocument();
    expect(asked).toBe(false);
  });
});
