import { useState } from 'react';
import { LogOut } from 'lucide-react';
import { apiErrorMessage } from '../../api/errors';
import { useLeaveCampaign } from '../../queries/campaigns';
import { useToast } from '../../hooks/useToast';
import type { Campaign } from '../../types/campaign';
import Button from '../ui/Button';
import Modal from '../ui/Modal';

/**
 * A player's Leave button for a campaign they play in, with its confirmation (D245). The server refuses while one of
 * their characters is in an encounter under way, and the dialog then shows why.
 */
export default function LeaveCampaignButton({ campaign }: { campaign: Campaign }) {
  const leave = useLeaveCampaign();
  const toast = useToast();
  const [confirming, setConfirming] = useState(false);
  const leaving = leave.isPending;

  function open() {
    leave.reset();
    setConfirming(true);
  }

  function handleLeave() {
    leave.mutate(campaign.id, {
      onSuccess: () => {
        setConfirming(false);
        toast.success(`You left ${campaign.name}`);
      },
    });
  }

  return (
    <>
      <Button size="sm" variant="secondary" onClick={open} aria-label={`Leave ${campaign.name}`}>
        <LogOut className="w-3.5 h-3.5" />
        Leave
      </Button>
      {confirming && (
        <Modal
          title="Leave campaign"
          onClose={() => setConfirming(false)}
          dismissible={!leaving}
          footer={(
            <>
              <Button variant="secondary" onClick={() => setConfirming(false)} disabled={leaving}>Cancel</Button>
              <Button variant="danger" onClick={handleLeave} loading={leaving}>Leave</Button>
            </>
          )}
        >
          <p className="font-body text-[15px] font-semibold text-muted">
            Leave <span className="text-ink">{campaign.name}</span>? Your characters in it leave the campaign too, and
            any encounters the DM is preparing; you keep the characters. To come back you need the invite code, and
            the campaign must be open.
          </p>
          {leave.error && (
            <p role="alert" className="text-debuff font-body text-[15px] mt-3">{apiErrorMessage(leave.error)}</p>
          )}
        </Modal>
      )}
    </>
  );
}
