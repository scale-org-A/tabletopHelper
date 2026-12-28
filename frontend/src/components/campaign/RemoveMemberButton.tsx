import { useState } from 'react';
import { UserMinus } from 'lucide-react';
import { apiErrorMessage } from '../../api/errors';
import { useRemoveCampaignMember } from '../../queries/campaigns';
import { useToast } from '../../hooks/useToast';
import type { Campaign, CampaignMember } from '../../types/campaign';
import Button from '../ui/Button';
import IconButton from '../ui/IconButton';
import Modal from '../ui/Modal';

interface RemoveMemberButtonProps {
  campaign: Campaign;
  member: CampaignMember;
  /** An icon alone, for a member listed as a small chip */
  compact?: boolean;
}

/**
 * The DM's Remove button for a player in their campaign, with its confirmation (D245). The server refuses while one of
 * the player's characters is in an encounter under way, and the dialog then shows why.
 */
export default function RemoveMemberButton({ campaign, member, compact = false }: RemoveMemberButtonProps) {
  const removeMember = useRemoveCampaignMember();
  const toast = useToast();
  const [confirming, setConfirming] = useState(false);
  const removing = removeMember.isPending;

  function open() {
    removeMember.reset();
    setConfirming(true);
  }

  function handleRemove() {
    removeMember.mutate({ campaignId: campaign.id, userId: member.userId }, {
      onSuccess: () => {
        setConfirming(false);
        toast.success(`${member.displayName} was removed from ${campaign.name}`);
      },
    });
  }

  return (
    <>
      {compact ? (
        <IconButton label={`Remove ${member.displayName}`} onClick={open} className="text-faint hover:text-debuff transition-colors">
          <UserMinus className="w-3.5 h-3.5" />
        </IconButton>
      ) : (
        <Button size="sm" variant="secondary" onClick={open} aria-label={`Remove ${member.displayName}`}>
          <UserMinus className="w-3.5 h-3.5" />
          Remove
        </Button>
      )}
      {confirming && (
        <Modal
          title="Remove player"
          onClose={() => setConfirming(false)}
          dismissible={!removing}
          footer={(
            <>
              <Button variant="secondary" onClick={() => setConfirming(false)} disabled={removing}>Cancel</Button>
              <Button variant="danger" onClick={handleRemove} loading={removing}>Remove</Button>
            </>
          )}
        >
          <p className="font-body text-[15px] font-semibold text-muted">
            Remove <span className="text-ink">{member.displayName}</span> from {campaign.name}? Their characters leave
            the campaign and any encounters you are preparing; the characters themselves are kept. They can rejoin
            with the invite code while the campaign is open.
          </p>
          {removeMember.error && (
            <p role="alert" className="text-debuff font-body text-[15px] mt-3">{apiErrorMessage(removeMember.error)}</p>
          )}
        </Modal>
      )}
    </>
  );
}
