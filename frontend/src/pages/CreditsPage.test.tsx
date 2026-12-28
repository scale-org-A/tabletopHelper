import { describe, expect, it, beforeEach } from 'vitest';
import { screen, within } from '@testing-library/react';
import { render, setupAuthToken } from '../test/test-utils';
import CreditsPage from './CreditsPage';

describe('CreditsPage', () => {
  beforeEach(() => {
    setupAuthToken();
    window.history.pushState({}, '', '/credits');
  });

  it('credits each token icon to its author on game-icons.net, under CC BY 3.0 with a link to the licence', () => {
    render(<CreditsPage />);

    expect(screen.getByRole('heading', { name: 'Credits' })).toBeInTheDocument();
    const table = screen.getByRole('table', { name: 'Each icon, its author and its source' });
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows).toHaveLength(28);
    expect(within(rows[1]).getByText('Lyre')).toBeInTheDocument();
    expect(within(rows[1]).getByText('Lorc')).toBeInTheDocument();
    expect(within(rows[1]).getByRole('link', { name: 'game-icons.net: Lyre by Lorc' }))
      .toHaveAttribute('href', 'https://game-icons.net/1x1/lorc/lyre.html');
    expect(within(rows[1]).getByRole('link', { name: 'CC BY 3.0' }))
      .toHaveAttribute('href', 'https://creativecommons.org/licenses/by/3.0/');
    expect(screen.getByRole('link', { name: 'Creative Commons Attribution 3.0 (CC BY 3.0)' }))
      .toHaveAttribute('href', 'https://creativecommons.org/licenses/by/3.0/');
  });
});
