import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import TokenImageField from './TokenImageField';

// jsdom loads no pictures and draws nothing: a picture "loads" as 400 × 300, and the canvas records what it is asked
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

describe('TokenImageField', () => {
  beforeEach(() => {
    vi.stubGlobal('Image', LoadingImage);
    URL.createObjectURL = vi.fn(() => 'blob:picture');
    URL.revokeObjectURL = vi.fn();
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(context as never);
    vi.spyOn(HTMLCanvasElement.prototype, 'toBlob')
      .mockImplementation(callback => callback(new Blob(['webp'], { type: 'image/webp' })));
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("shows the default token, the class's icon, until a picture is chosen", () => {
    render(<TokenImageField name="Aria" imageSrc={null} characterClass="Wizard" onImage={vi.fn()} onRemove={vi.fn()} />);

    expect(screen.getByRole('img', { name: "Aria's default token" })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Upload image' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Remove image' })).not.toBeInTheDocument();
  });

  it('crops a chosen picture in a dialog, moved with the keys and zoomed with the slider, and hands on the circle', async () => {
    const onImage = vi.fn();
    const user = userEvent.setup();
    render(<TokenImageField name="Aria" imageSrc={null} characterClass="Wizard" onImage={onImage} onRemove={vi.fn()} />);

    await user.upload(screen.getByLabelText('Upload token image'), new File(['png'], 'aria.png', { type: 'image/png' }));
    const dialog = await screen.findByRole('dialog', { name: 'Crop token image' });
    await waitFor(() => expect(screen.getByRole('button', { name: 'Use image' })).toBeEnabled());
    const zoom = screen.getByLabelText('Zoom');
    expect(zoom).toHaveValue('1');
    screen.getByRole('application', { name: 'Token crop preview' }).focus();
    await user.keyboard('{ArrowRight}+');
    expect(Number((zoom as HTMLInputElement).value)).toBeCloseTo(1.1);

    await user.click(screen.getByRole('button', { name: 'Use image' }));

    await waitFor(() => expect(onImage).toHaveBeenCalledTimes(1));
    expect(onImage.mock.calls[0][0]).toBeInstanceOf(Blob);
    expect((onImage.mock.calls[0][0] as Blob).type).toBe('image/webp');
    expect(dialog).not.toBeInTheDocument();
    // The circle is cut out at 256 px
    expect(context.clip).toHaveBeenCalled();
  });

  it('cancels the crop without handing on anything', async () => {
    const onImage = vi.fn();
    const user = userEvent.setup();
    render(<TokenImageField name="Aria" imageSrc={null} characterClass="Wizard" onImage={onImage} onRemove={vi.fn()} />);

    await user.upload(screen.getByLabelText('Upload token image'), new File(['png'], 'aria.png', { type: 'image/png' }));
    await user.click(await screen.findByRole('button', { name: 'Cancel' }));

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(onImage).not.toHaveBeenCalled();
  });

  it('shows the token image with Replace and Remove, and says what went wrong', async () => {
    const onRemove = vi.fn();
    const user = userEvent.setup();
    render(<TokenImageField name="Aria" imageSrc="blob:token" characterClass="Wizard" onImage={vi.fn()}
      onRemove={onRemove} error="The image is too large" />);

    expect(screen.getByRole('img', { name: "Aria's token image" })).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('The image is too large');
    await user.click(screen.getByRole('button', { name: 'Remove image' }));
    expect(onRemove).toHaveBeenCalled();
    expect(screen.getByRole('button', { name: 'Replace image' })).toBeInTheDocument();
  });
});
