import { useState } from 'react';
import { Radar } from 'lucide-react';
import { apiErrorMessage } from '../../api/errors';
import { useEncounterAction } from '../../queries/encounters';
import type { AreaPrompt, EncounterParticipant, SpellTrigger } from '../../types/encounter';
import { SPELL_TRIGGERS, promptLine, effectLine } from '../../utils/areaPrompts';
import Button from '../ui/Button';

/**
 * The DM's prompts that a lasting area or an aura has reached creatures on the Battle Map (D246, phase 5), oldest first.
 * Nothing happens until the DM answers. Apply runs the existing rules with one click: a Spell Effect's trigger, as if
 * picked in the spell effect reminder, or an aura's save, damage and conditions. A trait the server can't express shows
 * its text, for the DM to apply by hand and then mark done. Adjust opens a Spell Effect's pop-up to change its targets,
 * advantage or modifiers first. Players never see these.
 */
export default function AreaPromptList({ prompts, participants, onAdjust }: {
  prompts: readonly AreaPrompt[];
  participants: readonly EncounterParticipant[];
  /** Opens a Spell Effect's prompt in its pop-up, to change what Apply would send. */
  onAdjust: (prompt: AreaPrompt) => void;
}) {
  const actions = useEncounterAction();
  const [busyId, setBusyId] = useState<string | null>(null);
  const [error, setError] = useState('');
  if (prompts.length === 0) return null;
  const names = new Map(participants.map(p => [p.id, p.displayName]));

  async function run(id: string, command: () => Promise<unknown>) {
    setBusyId(id);
    try {
      await command();
      setError('');
    } catch (err: unknown) {
      setError(apiErrorMessage(err));
    } finally {
      setBusyId(null);
    }
  }

  function apply(prompt: AreaPrompt) {
    if (prompt.kind === 'SPELL_AREA' && prompt.effectId && SPELL_TRIGGERS.includes(prompt.moment)) {
      void run(prompt.id, () => actions.repeatSpellEffect({
        targetIds: prompt.creatureIds,
        effectId: prompt.effectId,
        trigger: prompt.moment as SpellTrigger,
        ...(prompt.uses && prompt.uses > 1 ? { uses: prompt.uses } : {}),
        promptId: prompt.id,
      }, prompt.sourceId));
      return;
    }
    void run(prompt.id, () => actions.applyAreaPrompt(prompt.id));
  }

  const busy = busyId !== null;
  return (
    <section aria-label="Battle map prompts" className="bg-cls-warlock/5 border border-cls-warlock/30 px-3 py-2 mb-4 space-y-2">
      <div className="flex items-center justify-between gap-2">
        <p className="flex items-center gap-1.5 font-heading text-[13px] font-semibold tracking-[0.01em] text-cls-warlock">
          <Radar className="w-3.5 h-3.5" aria-hidden="true" />
          On the map ({prompts.length})
        </p>
        {prompts.length > 1 && (
          <button type="button" disabled={busy} onClick={() => void run('all', () => actions.dismissAreaPrompt())}
            className="font-body text-[13px] font-semibold text-muted hover:text-ink underline disabled:opacity-50">
            Dismiss all
          </button>
        )}
      </div>
      {error && <p role="alert" className="font-body text-[14px] font-semibold text-debuff">{error}</p>}
      <ul className="space-y-2">
        {prompts.map(prompt => {
          const spell = prompt.kind === 'SPELL_AREA';
          const oneClick = spell || !!prompt.effect;
          return (
            <li key={prompt.id} className="flex flex-wrap items-center gap-2">
              <div className="flex-1 min-w-[14rem]">
                <p className="font-body text-[15px] font-semibold text-ink">{promptLine(prompt, names)}</p>
                {prompt.effect && (
                  <p className="font-body text-[13px] font-semibold text-muted">{effectLine(prompt.effect)}</p>
                )}
                {!oneClick && prompt.text && (
                  <details className="font-body text-[13px] text-muted">
                    <summary className="cursor-pointer font-semibold">Apply it by hand: what it says</summary>
                    <p className="mt-1 whitespace-pre-line">{prompt.text}</p>
                  </details>
                )}
              </div>
              <div className="flex gap-1">
                {oneClick && (
                  <Button size="sm" disabled={busy} onClick={() => apply(prompt)}
                    aria-label={`Apply: ${promptLine(prompt, names)}`}>
                    {busyId === prompt.id ? 'Applying...' : 'Apply'}
                  </Button>
                )}
                {spell && (
                  <Button size="sm" variant="secondary" disabled={busy} onClick={() => onAdjust(prompt)}>Adjust</Button>
                )}
                <Button size="sm" variant="secondary" disabled={busy}
                  onClick={() => void run(prompt.id, () => actions.dismissAreaPrompt(prompt.id))}
                  aria-label={`${oneClick ? 'Dismiss' : 'Done'}: ${promptLine(prompt, names)}`}>
                  {oneClick ? 'Dismiss' : 'Done'}
                </Button>
              </div>
            </li>
          );
        })}
      </ul>
    </section>
  );
}
