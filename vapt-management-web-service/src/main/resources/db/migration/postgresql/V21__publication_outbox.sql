CREATE TABLE report_notice (
    batch_id uuid NOT NULL,
    section_id text NOT NULL,
    recipient_id bigint NOT NULL,
    kind text NOT NULL CHECK (kind IN ('PUBLISHED','CORRECTION','RCA')),
    status text NOT NULL DEFAULT 'PENDING',
    attempts integer NOT NULL DEFAULT 0,
    due_at timestamptz NOT NULL DEFAULT now()+interval '3 minutes',
    completed_at timestamptz,
    PRIMARY KEY(batch_id,kind,recipient_id)
);
CREATE INDEX report_notice_due ON report_notice(due_at) WHERE status IN ('PENDING','SENDING');
