import NavBar from '../components/common/NavBar';
import { ICON_CREDITS } from '../map/tokenIcons';

const LICENCE_URL = 'https://creativecommons.org/licenses/by/3.0/';

/**
 * Credits for the work the app uses from others (D246): the Battle Map's default token icons come from game-icons.net
 * under Creative Commons Attribution 3.0, which asks that each icon's author is named, with the licence.
 */
export default function CreditsPage() {
  return (
    <div className="min-h-screen bg-page">
      <NavBar />
      <main className="max-w-3xl mx-auto px-4 py-8 space-y-6">
        <h1 className="font-heading text-[22px] font-bold text-ink">Credits</h1>
        <section aria-labelledby="icons-heading" className="bg-card border border-rule p-5 space-y-4">
          <h2 id="icons-heading" className="font-heading text-[17px] font-semibold text-ink">Battle map token icons</h2>
          <p className="font-body text-[15px] font-semibold text-muted leading-relaxed">
            The class and creature-type icons on battle map tokens are from{' '}
            <a href="https://game-icons.net/" target="_blank" rel="noreferrer"
              className="text-ink underline underline-offset-2">game-icons.net</a>, used under the{' '}
            <a href={LICENCE_URL} target="_blank" rel="noreferrer license" className="text-ink underline underline-offset-2">
              Creative Commons Attribution 3.0 (CC BY 3.0)
            </a>{' '}
            licence. They are shown in white over a coloured circle.
          </p>
          <table className="w-full font-body text-[14px] font-semibold text-muted">
            <caption className="sr-only">Each icon, its author and its source</caption>
            <thead>
              <tr className="text-left font-heading text-[11px] tracking-[0.1em] uppercase text-faint border-b border-rule">
                <th scope="col" className="py-2 pr-3">Icon</th>
                <th scope="col" className="py-2 pr-3">Author</th>
                <th scope="col" className="py-2">Source</th>
              </tr>
            </thead>
            <tbody>
              {ICON_CREDITS.map(credit => (
                <tr key={credit.file} className="border-b border-rule-light">
                  <td className="py-1.5 pr-3 text-ink">{credit.title}</td>
                  <td className="py-1.5 pr-3">{credit.author}</td>
                  <td className="py-1.5">
                    <a href={credit.url} target="_blank" rel="noreferrer" className="underline underline-offset-2 hover:text-ink">
                      game-icons.net<span className="sr-only">: {credit.title} by {credit.author}</span>
                    </a>
                    {' · '}
                    <a href={LICENCE_URL} target="_blank" rel="noreferrer license" className="underline underline-offset-2 hover:text-ink">
                      CC BY 3.0
                    </a>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      </main>
    </div>
  );
}
