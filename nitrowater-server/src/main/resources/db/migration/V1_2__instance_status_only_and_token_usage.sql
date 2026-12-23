-- ============================================================
-- nitrowater_biz · V1_2 (simplified VeloChatX instance integration + per-message token usage)
-- Production applied V1_1 at its 2026-11-24 schema; the later edits that were folded into V1_1
-- are restored here as an incremental migration so V1_1 stays frozen.
-- ============================================================

-- Legacy ROTATED (1) is no longer a valid status; fold any such row into REVOKED (2).
UPDATE instance_credential SET status = 2 WHERE status = 1;

-- Simplified status-only flow: remove monitoring / rotation columns and the command audit table.
ALTER TABLE instance_credential
  DROP COLUMN key_prefix,
  DROP COLUMN key_last4,
  DROP COLUMN scopes,
  MODIFY COLUMN status TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '0=ACTIVE 2=REVOKED';

DROP TABLE IF EXISTS instance_command_audit;

-- ------------------------------------------------------------
-- Per-message token usage for the NitroBot transcript.
-- Existing rows default to 0/0/false, so old assistant messages simply render without a usage chip.
-- ------------------------------------------------------------
ALTER TABLE ai_message
  ADD COLUMN input_tokens    BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT 'Prompt tokens of the turn (provider-reported or estimated)' AFTER tokens,
  ADD COLUMN output_tokens   BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT 'Completion tokens of the turn (provider-reported or estimated)' AFTER input_tokens,
  ADD COLUMN usage_estimated TINYINT(1)      NOT NULL DEFAULT 0 COMMENT '1=provider omitted usage metadata; the stored numbers are character-based estimates' AFTER output_tokens;
