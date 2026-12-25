-- One row per uploaded file. Chunks in vector_store point back here via metadata.document_id.
CREATE TABLE documents (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    filename     text        NOT NULL,
    content_hash text        NOT NULL UNIQUE,   -- SHA-256 of the file bytes, used to skip duplicates
    size_bytes   bigint,
    status       varchar(16) NOT NULL,          -- PROCESSING, READY or FAILED
    chunks       integer,
    error        text,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now()
);

-- Speeds up filtering and deleting chunks by document (Spring AI filters use jsonpath on metadata).
CREATE INDEX vector_store_metadata_idx ON vector_store USING gin ((metadata::jsonb) jsonb_path_ops);

-- Chunks uploaded before this migration have no document_id. Group them by filename into
-- "legacy" documents so they can be listed and deleted like new ones.
INSERT INTO documents (filename, content_hash, status, chunks)
SELECT src, 'legacy-' || md5(src), 'READY', count(*)
FROM (SELECT coalesce(metadata::jsonb ->> 'source', 'unknown') AS src
      FROM vector_store
      WHERE metadata::jsonb ->> 'document_id' IS NULL) legacy
GROUP BY src;

UPDATE vector_store v
SET metadata = (v.metadata::jsonb || jsonb_build_object('document_id', d.id::text))::json
FROM documents d
WHERE v.metadata::jsonb ->> 'document_id' IS NULL
  AND d.content_hash = 'legacy-' || md5(coalesce(v.metadata::jsonb ->> 'source', 'unknown'));

-- Conversation history for follow-up questions.
CREATE TABLE chat_messages (
    id              bigserial PRIMARY KEY,
    conversation_id uuid        NOT NULL,
    role            varchar(16) NOT NULL,       -- user or assistant
    content         text        NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX chat_messages_conversation_idx ON chat_messages (conversation_id, id);
