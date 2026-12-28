/** Marks a Closed Campaign (D245): nobody can join it and no encounter can be created or started in it. */
export default function ClosedBadge() {
  return (
    <span
      className="inline-block font-heading text-[11px] font-semibold tracking-[0.04em] px-2 py-0.5 border text-muted bg-page-alt border-rule"
      title="Closed: nobody can join and no encounter can be created or started until the DM reopens it"
    >
      Closed
    </span>
  );
}
