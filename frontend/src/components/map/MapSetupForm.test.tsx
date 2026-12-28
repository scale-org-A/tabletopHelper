import { describe, it, expect, beforeEach, vi } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { render, setupAuthToken } from '../../test/test-utils';
import { server } from '../../test/mocks/server';
import type { BattleMap, SavedMap } from '../../types/map';
import MapSetupForm from './MapSetupForm';

const image = (width: number, height: number) => ({
  id: 'img-001', sha256: 'abc', url: '/api/images/abc', contentType: 'image/png', width, height,
});

function renderForm(onSaved = vi.fn()) {
  render(<MapSetupForm encounterId="enc-001" current={null} onSaved={onSaved} />);
  return onSaved;
}

describe('MapSetupForm (D246)', () => {
  beforeEach(() => {
    setupAuthToken();
    URL.createObjectURL = vi.fn(() => 'blob:background');
    URL.revokeObjectURL = vi.fn();
    server.use(http.get('/api/images/:sha256', () => new HttpResponse(new Blob(['png']), { headers: { 'Content-Type': 'image/png' } })));
  });

  it('uploads a background, fills it with the grid and opens the map over it', async () => {
    let uploaded = '';
    let sent: unknown;
    server.use(
      http.post('/api/images', async ({ request }) => {
        uploaded = `${request.headers.get('Content-Type')} ${await request.text()}`;
        return HttpResponse.json(image(1400, 1050));
      }),
      http.put('/api/encounters/:id/map', async ({ request }) => {
        sent = await request.json();
        return HttpResponse.json({} as BattleMap);
      }),
    );
    const onSaved = renderForm();

    await userEvent.upload(screen.getByLabelText('Upload an image'), new File(['png'], 'cave.png', { type: 'image/png' }));
    expect(await screen.findByText('1400 × 1050 px')).toBeInTheDocument();
    // Sent as a multipart form, the file in its "file" part
    expect(uploaded).toMatch(/^multipart\/form-data; boundary=/);
    expect(uploaded).toContain('name="file"');
    expect(await screen.findByAltText('The uploaded background')).toHaveAttribute('src', 'blob:background');
    // 70 px squares fill 1,400 by 1,050 px with 20 by 15
    expect(screen.getByLabelText('Columns')).toHaveValue(20);
    expect(screen.getByLabelText('Rows')).toHaveValue(15);
    expect(screen.queryByRole('note')).not.toBeInTheDocument();

    await userEvent.clear(screen.getByLabelText('Grid offset x (px)'));
    await userEvent.type(screen.getByLabelText('Grid offset x (px)'), '10');
    await userEvent.click(screen.getByRole('button', { name: 'Open the map' }));
    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    expect(sent).toMatchObject({ backgroundImageId: 'img-001', widthCells: 20, heightCells: 15, offsetXPx: 10, offsetYPx: 0 });
  });

  it('warns that a small image may look blurry', async () => {
    server.use(http.post('/api/images', () => HttpResponse.json(image(800, 600))));
    renderForm();
    await userEvent.upload(screen.getByLabelText('Upload an image'), new File(['png'], 'small.png', { type: 'image/png' }));
    expect(await screen.findByRole('note')).toHaveTextContent('under 1,000 px');
  });

  it('refuses an image over 15 MB without uploading it', async () => {
    let uploads = 0;
    server.use(http.post('/api/images', () => {
      uploads++;
      return HttpResponse.json(image(10, 10));
    }));
    renderForm();
    const big = new File(['x'], 'huge.png', { type: 'image/png' });
    Object.defineProperty(big, 'size', { value: 16 * 1024 * 1024 });
    await userEvent.upload(screen.getByLabelText('Upload an image'), big);
    expect(await screen.findByRole('alert')).toHaveTextContent('The image is over 15 MB');
    expect(uploads).toBe(0);
  });

  it("shows the server's refusal of an upload", async () => {
    server.use(http.post('/api/images', () => HttpResponse.json({ error: 'Only PNG, JPEG and WebP images can be uploaded' }, { status: 415 })));
    renderForm();
    await userEvent.upload(screen.getByLabelText('Upload an image'), new File(['gif'], 'a.png', { type: 'image/png' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Only PNG, JPEG and WebP images can be uploaded');
  });

  it("fills an image with hexes by the hex grid's own spacing", async () => {
    server.use(http.post('/api/images', () => HttpResponse.json(image(1400, 1050))));
    renderForm();
    await userEvent.selectOptions(screen.getByLabelText('Grid'), 'HEX_POINTY');
    await userEvent.upload(screen.getByLabelText('Upload an image'), new File(['png'], 'cave.png', { type: 'image/png' }));
    await screen.findByText('1400 × 1050 px');

    // 70 px wide pointy hexes: odd rows shift half a hex, so 19 columns fit 1,400 px; rows are 3/4 of a hex apart
    // (about 60.6 px) and the last is a whole hex tall, so 16 fit 1,050 px
    expect(screen.getByLabelText('Columns')).toHaveValue(19);
    expect(screen.getByLabelText('Rows')).toHaveValue(16);
    expect(screen.getByLabelText('Hex width (px)')).toBeInTheDocument();
  });

  it("warns before saving that tokens which won't fit will come off the map", async () => {
    const current: BattleMap = {
      encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 20, heightCells: 15, diagonalRule: 'EVERY_FIVE',
      coverageRule: 'CENTRE', cellSizePx: 70, offsetXPx: 0, offsetYPx: 0, tokens: [
        { participantId: 'a', x: 2, y: 2, size: 'MEDIUM' },
        { participantId: 'b', x: 12, y: 2, size: 'MEDIUM' },
        { participantId: 'c', x: 9, y: 2, size: 'LARGE' },
      ],
    };
    const names: Record<string, string> = { a: 'Aria', b: 'Goblin 1', c: 'Ogre' };
    render(<MapSetupForm encounterId="enc-001" current={current} onSaved={vi.fn()} nameOf={id => names[id]} />);
    expect(screen.queryByRole('note')).not.toBeInTheDocument();

    await userEvent.clear(screen.getByLabelText('Columns'));
    await userEvent.type(screen.getByLabelText('Columns'), '10');
    // Naming them, so the DM knows whose tokens go (review 25 browser L11)
    expect(screen.getByRole('note'))
      .toHaveTextContent('2 tokens no longer fit (Goblin 1, Ogre) and will come off the map when you save.');
  });

  describe('the map library', () => {
    const crypt: SavedMap = {
      id: 'saved-crypt', name: 'Sunken Crypt', gridType: 'HEX_FLAT', widthCells: 24, heightCells: 18,
      diagonalRule: 'EVERY_FIVE', coverageRule: 'HALF', background: { ...image(1400, 1050), id: 'img-crypt', byteSize: 1024 },
      cellSizePx: 96.5, offsetXPx: 12, offsetYPx: -4,
    };

    function renderWithLibrary(onSaved = vi.fn()) {
      render(<MapSetupForm encounterId="enc-001" campaignId="camp-001" current={null} onSaved={onSaved} />);
      return onSaved;
    }

    it('fills the form from a saved map as a copy, which opening the map then sends', async () => {
      let sent: unknown;
      server.use(
        http.get('/api/campaigns/:id/map-library', () => HttpResponse.json([crypt])),
        http.put('/api/encounters/:id/map', async ({ request }) => {
          sent = await request.json();
          return HttpResponse.json({} as BattleMap);
        }),
      );
      const onSaved = renderWithLibrary();

      await userEvent.selectOptions(await screen.findByLabelText('Start from a saved map'), 'saved-crypt');
      // Choosing alone fills nothing, as a keyboard's arrows change the choice as they go (review 25 L9)
      expect(screen.queryByText('Filled from Sunken Crypt', { exact: false })).not.toBeInTheDocument();
      await userEvent.click(screen.getByRole('button', { name: 'Fill the form' }));

      expect(screen.getByLabelText('Grid')).toHaveValue('HEX_FLAT');
      expect(screen.getByLabelText('Columns')).toHaveValue(24);
      expect(screen.getByLabelText('Hex height (px)')).toHaveValue(96.5);
      expect(screen.getByText('1400 × 1050 px')).toBeInTheDocument();
      expect(screen.getByRole('status')).toHaveTextContent('Filled from Sunken Crypt');
      await userEvent.click(screen.getByRole('button', { name: 'Open the map' }));
      await waitFor(() => expect(onSaved).toHaveBeenCalled());
      expect(sent).toEqual({
        gridType: 'HEX_FLAT', widthCells: 24, heightCells: 18, diagonalRule: 'EVERY_FIVE', coverageRule: 'HALF',
        backgroundImageId: 'img-crypt', cellSizePx: 96.5, offsetXPx: 12, offsetYPx: -4,
      });
    });

    it("saves the form's settings under a name, Enter included, without opening the map", async () => {
      let sent: unknown;
      let opened = false;
      server.use(
        http.post('/api/campaigns/:id/map-library', async ({ request }) => {
          sent = await request.json();
          return HttpResponse.json({ ...crypt, id: 'saved-new', name: 'Goblin Cave' }, { status: 201 });
        }),
        http.put('/api/encounters/:id/map', () => {
          opened = true;
          return HttpResponse.json({} as BattleMap);
        }),
      );
      const onSaved = renderWithLibrary();
      expect(await screen.findByText(/No saved maps yet/)).toBeInTheDocument();

      await userEvent.click(screen.getByRole('button', { name: 'Save to library' }));
      expect(screen.getByRole('alert')).toHaveTextContent('Give the map a name to save it');
      await userEvent.type(screen.getByLabelText('Save these settings as'), '  Goblin Cave {Enter}');

      expect(await screen.findByRole('status')).toHaveTextContent('Saved as Goblin Cave.');
      expect(sent).toEqual({
        name: 'Goblin Cave',
        settings: {
          gridType: 'SQUARE', widthCells: 20, heightCells: 15, diagonalRule: 'EVERY_FIVE', coverageRule: 'CENTRE',
          backgroundImageId: null, cellSizePx: 70, offsetXPx: 0, offsetYPx: 0,
        },
      });
      expect(screen.getByLabelText('Save these settings as')).toHaveValue('');
      expect(opened).toBe(false);
      expect(onSaved).not.toHaveBeenCalled();
    });

    it("shows the server's refusal of a name already taken", async () => {
      server.use(http.post('/api/campaigns/:id/map-library', () =>
        HttpResponse.json({ error: 'The map library already has a map called Sunken Crypt' }, { status: 409 })));
      renderWithLibrary();

      await userEvent.type(await screen.findByLabelText('Save these settings as'), 'Sunken Crypt');
      await userEvent.click(screen.getByRole('button', { name: 'Save to library' }));

      expect(await screen.findByRole('alert')).toHaveTextContent('already has a map called Sunken Crypt');
    });

    it('renames and deletes a saved map, deleting only once confirmed', async () => {
      let library: SavedMap[] = [crypt];
      let renamedTo: unknown;
      let deleted = '';
      server.use(
        http.get('/api/campaigns/:id/map-library', () => HttpResponse.json(library)),
        http.patch('/api/campaigns/:id/map-library/:savedMapId', async ({ request }) => {
          renamedTo = await request.json();
          library = [{ ...crypt, name: 'Drowned Crypt' }];
          return HttpResponse.json(library[0]);
        }),
        http.delete('/api/campaigns/:id/map-library/:savedMapId', ({ params }) => {
          deleted = params.savedMapId as string;
          library = [];
          return new HttpResponse(null, { status: 204 });
        }),
      );
      renderWithLibrary();

      await userEvent.click(await screen.findByText('Manage saved maps (1)'));
      await userEvent.click(screen.getByRole('button', { name: 'Rename Sunken Crypt' }));
      const field = screen.getByLabelText('New name for Sunken Crypt');
      await userEvent.clear(field);
      await userEvent.type(field, 'Drowned Crypt');
      await userEvent.click(screen.getByRole('button', { name: 'Save name' }));

      expect(await screen.findByRole('status')).toHaveTextContent('Renamed to Drowned Crypt.');
      expect(renamedTo).toEqual({ name: 'Drowned Crypt' });

      await userEvent.click(await screen.findByRole('button', { name: 'Delete Drowned Crypt' }));
      expect(deleted).toBe('');
      expect(screen.getByText(/Maps already set up from it stay as they are/)).toBeInTheDocument();
      await userEvent.click(screen.getByRole('button', { name: 'Yes, delete Drowned Crypt' }));

      await waitFor(() => expect(deleted).toBe('saved-crypt'));
      expect(await screen.findByText(/No saved maps yet/)).toBeInTheDocument();
    });

    it('is left out without a campaign', () => {
      renderForm();
      expect(screen.queryByRole('group', { name: 'Map library' })).not.toBeInTheDocument();
    });
  });
});
