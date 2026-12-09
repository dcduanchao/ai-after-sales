CREATE INDEX idx_outbox_expired ON outbox_event(event_type, status, lease_until, id);
