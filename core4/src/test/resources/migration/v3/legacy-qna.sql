-- The tables of the v3 Q&A service which the migration reads, with the rows the step tests expect.
-- Runs once per application context.
CREATE SCHEMA legacy_qna;
CREATE TABLE legacy_qna.settings (
  room_id uuid PRIMARY KEY,
  direct_send boolean NOT NULL DEFAULT true,
  readonly boolean NOT NULL DEFAULT false,
  disabled boolean NOT NULL DEFAULT false
);
CREATE TABLE legacy_qna.comment (
  id uuid PRIMARY KEY,
  ack boolean NOT NULL,
  answer text,
  body text,
  correct integer NOT NULL,
  creator_id uuid,
  favorite boolean NOT NULL,
  room_id uuid,
  tag varchar(255),
  timestamp timestamp
);
CREATE TABLE legacy_qna.vote (
  comment_id uuid NOT NULL REFERENCES legacy_qna.comment (id),
  user_id uuid NOT NULL,
  vote integer NOT NULL,
  PRIMARY KEY (comment_id, user_id)
);
INSERT INTO legacy_qna.settings (room_id, direct_send, readonly, disabled) VALUES
  ('a0000000-0000-0000-0000-000000000011', false, false, false),
  ('a0000000-0000-0000-0000-000000000012', true, true, false),
  ('a0000000-0000-0000-0000-000000000013', true, false, true);
INSERT INTO legacy_qna.comment
  (id, ack, answer, body, correct, creator_id, favorite, room_id, tag, timestamp) VALUES
  ('11111111-0000-0000-0000-000000000001', true, '  The answer  ', 'Tagged question', 1,
   'b0000000-0000-0000-0000-000000000012', true, 'a0000000-0000-0000-0000-000000000011',
   ' Spaced ', '2025-08-01 10:00:00'),
  ('11111111-0000-0000-0000-000000000002', false, NULL, 'Anonymous question', 2,
   '00000000-0000-0000-0000-000000000000', false, 'a0000000-0000-0000-0000-000000000011',
   'Nope', '2025-08-02 10:00:00');
INSERT INTO legacy_qna.vote (comment_id, user_id, vote) VALUES
  ('11111111-0000-0000-0000-000000000001', 'b0000000-0000-0000-0000-000000000011', 1),
  ('11111111-0000-0000-0000-000000000001', 'b0000000-0000-0000-0000-000000000019', -1),
  ('11111111-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000000', 1);
