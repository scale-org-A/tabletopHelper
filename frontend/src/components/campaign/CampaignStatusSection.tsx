import { useId, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Lock, LockOpen, Trash2, TriangleAlert } from 'lucide-react';
import { apiErrorMessage } from '../../api/errors';
import { useDeleteCampaign, useSetCampaignOpen } from '../../queries/campaigns';
import { useToast } from '../../hooks/useToast';
import type { Campaign } from '../../types/campaign';
import Button from '../ui/Button';
import Input from '../ui/Input';
import Modal from '../ui/Modal';

/**
 * The DM's controls for the campaign itself (D245): closing and reopening it, and, in a danger zone, deleting it once
 * its name has been typed. Deleting goes to the DM dashboard.
 */
export default function CampaignStatusSection({ campaign }: { campaign: Campaign }) {
  const setOpen = useSetCampaignOpen();
  const deleteCampaign = useDeleteCampaign();
  const toast = useToast();
  const navigate = useNavigate();
  const [confirmingDelete, setConfirmingDelete] = useState(false);
  const [typedName, setTypedName] = useState('');
  const deleteHintId = useId();
  const closed = !campaign.isActive;
  const deleting = deleteCampaign.isPending;

  function toggleOpen() {
    setOpen.mutate({ campaignId: campaign.id, open: closed }, {
      onSuccess: () => toast.success(closed ? 'Campaign reopened' : 'Campaign closed'),
    });
  }

  function openDelete() {
    deleteCampaign.reset();
    setTypedName('');
    setConfirmingDelete(true);
  }

  function handleDelete() {
    if (typedName !== campaign.name) return;
    deleteCampaign.mutate(campaign.id, {
      onSuccess: () => {
        toast.success(`${campaign.name} was deleted`);
        navigate('/dm');
      },
    });
  }

  return (
    <section className="mt-8">
      <h2 className="font-heading text-[13px] font-semibold tracking-[0.1em] uppercase text-faint mb-3 flex items-center gap-2">
        {closed ? <Lock className="w-3.5 h-3.5" /> : <LockOpen className="w-3.5 h-3.5" />} Campaign Status
      </h2>
      <div className="bg-card border border-rule p-3 flex items-start justify-between gap-4 flex-wrap">
        <p className="font-body text-[13px] font-semibold text-faint max-w-md">
          {closed
            ? 'Closed: nobody can join and no encounter can be created or started. Everything else, reading included, still works.'
            : 'Open: players can join with the invite code. Close it to stop new players joining and new encounters starting.'}
        </p>
        <Button size="sm" variant="secondary" onClick={toggleOpen} loading={setOpen.isPending}>
          {closed ? 'Reopen campaign' : 'Close campaign'}
        </Button>
      </div>
      {setOpen.error && (
        <p role="alert" className="font-body text-[13px] font-semibold text-debuff mt-2">{apiErrorMessage(setOpen.error)}</p>
      )}

      <div className="mt-4 border border-debuff p-3 flex items-start justify-between gap-4 flex-wrap">
        <div className="max-w-md">
          <p className="font-heading text-[15px] font-bold text-debuff flex items-center gap-1.5">
            <TriangleAlert className="w-4 h-4" /> Danger zone
          </p>
          <p className="font-body text-[13px] font-semibold text-faint">
            Deleting the campaign removes its encounters, their combat logs and every membership for good. Characters
            are kept, in no campaign.
          </p>
        </div>
        <Button size="sm" variant="danger" onClick={openDelete}>
          <Trash2 className="w-3.5 h-3.5" />
          Delete campaign
        </Button>
      </div>

      {confirmingDelete && (
        <Modal
          title="Delete campaign"
          onClose={() => setConfirmingDelete(false)}
          dismissible={!deleting}
          footer={(
            <>
              <Button variant="secondary" onClick={() => setConfirmingDelete(false)} disabled={deleting}>Cancel</Button>
              <Button variant="danger" onClick={handleDelete} loading={deleting} disabled={typedName !== campaign.name}>
                Delete
              </Button>
            </>
          )}
        >
          <p className="font-body text-[15px] font-semibold text-muted mb-1">
            Delete <span className="text-ink">{campaign.name}</span>? Its encounters, their combat logs and its
            memberships are removed and cannot be recovered. Its characters are kept, in no campaign.
          </p>
          <p id={deleteHintId} className="font-body text-[14px] text-faint mb-4">
            Type the campaign's name below to confirm.
          </p>
          <Input
            label="Campaign name"
            hideLabel
            aria-describedby={deleteHintId}
            type="text"
            value={typedName}
            onChange={e => setTypedName(e.target.value)}
            placeholder={campaign.name}
            autoFocus
          />
          {deleteCampaign.error && (
            <p role="alert" className="text-debuff font-body text-[15px] mt-3">{apiErrorMessage(deleteCampaign.error)}</p>
          )}
        </Modal>
      )}
    </section>
  );
}
