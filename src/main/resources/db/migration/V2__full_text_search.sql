-- Keyword side of hybrid search. Postgres keeps this column up to date on every insert/update.
-- The 'simple' configuration lowercases and splits words without language-specific stemming,
-- so it behaves the same for English, Turkish and exact tokens such as error codes.
ALTER TABLE vector_store
    ADD COLUMN IF NOT EXISTS content_tsv tsvector
    GENERATED ALWAYS AS (to_tsvector('simple', coalesce(content, ''))) STORED;

CREATE INDEX IF NOT EXISTS vector_store_content_tsv_idx
    ON vector_store USING gin (content_tsv);
