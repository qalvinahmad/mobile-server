-- Roles and schemas the backend expects. Safe to run again.
\set ON_ERROR_STOP 1
DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'anon') THEN CREATE ROLE anon NOLOGIN NOINHERIT; END IF;
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'authenticated') THEN CREATE ROLE authenticated NOLOGIN NOINHERIT; END IF;
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'service_role') THEN CREATE ROLE service_role NOLOGIN NOINHERIT BYPASSRLS; END IF;
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'authenticator') THEN CREATE ROLE authenticator LOGIN NOINHERIT; END IF;
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'supabase_auth_admin') THEN CREATE ROLE supabase_auth_admin LOGIN NOINHERIT CREATEROLE; END IF;
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'backend_admin') THEN CREATE ROLE backend_admin LOGIN BYPASSRLS; END IF;
END $$;
ALTER ROLE authenticator PASSWORD :'db_password';
ALTER ROLE supabase_auth_admin PASSWORD :'db_password';
ALTER ROLE supabase_auth_admin SET search_path = auth;
GRANT anon, authenticated, service_role TO authenticator;
GRANT anon, authenticated, service_role TO backend_admin;
GRANT CREATE ON DATABASE backend TO supabase_auth_admin, backend_admin;

CREATE EXTENSION IF NOT EXISTS pgcrypto;
ALTER SCHEMA public OWNER TO backend_admin;
GRANT USAGE ON SCHEMA public TO anon, authenticated, service_role;
-- New tables are reachable through the API as in Supabase; row level security decides the rest.
ALTER DEFAULT PRIVILEGES FOR ROLE backend_admin IN SCHEMA public GRANT ALL ON TABLES TO anon, authenticated, service_role;
ALTER DEFAULT PRIVILEGES FOR ROLE backend_admin IN SCHEMA public GRANT ALL ON SEQUENCES TO anon, authenticated, service_role;
ALTER DEFAULT PRIVILEGES FOR ROLE backend_admin IN SCHEMA public GRANT EXECUTE ON FUNCTIONS TO anon, authenticated, service_role;

CREATE SCHEMA IF NOT EXISTS auth AUTHORIZATION supabase_auth_admin;
GRANT USAGE ON SCHEMA auth TO anon, authenticated, service_role, backend_admin;
-- Lets project tables point at auth.users.
ALTER DEFAULT PRIVILEGES FOR ROLE supabase_auth_admin IN SCHEMA auth GRANT SELECT, REFERENCES ON TABLES TO backend_admin;

CREATE SCHEMA IF NOT EXISTS storage AUTHORIZATION backend_admin;
GRANT USAGE ON SCHEMA storage TO anon, authenticated, service_role;
SET ROLE backend_admin;
CREATE TABLE IF NOT EXISTS storage.buckets (
  id text PRIMARY KEY,
  name text NOT NULL UNIQUE,
  public boolean NOT NULL DEFAULT false,
  file_size_limit bigint,
  allowed_mime_types text[],
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS storage.objects (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  bucket_id text NOT NULL REFERENCES storage.buckets,
  name text NOT NULL,
  version uuid NOT NULL,
  owner_id text,
  metadata jsonb,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (bucket_id, name)
);
ALTER TABLE storage.buckets ENABLE ROW LEVEL SECURITY;
ALTER TABLE storage.objects ENABLE ROW LEVEL SECURITY;
GRANT ALL ON storage.buckets, storage.objects TO anon, authenticated, service_role;

CREATE OR REPLACE FUNCTION storage.foldername(name text) RETURNS text[] LANGUAGE sql IMMUTABLE AS
$$ SELECT (string_to_array(name, '/'))[1:array_length(string_to_array(name, '/'), 1) - 1] $$;
CREATE OR REPLACE FUNCTION storage.filename(name text) RETURNS text LANGUAGE sql IMMUTABLE AS
$$ SELECT split_part(name, '/', -1) $$;
CREATE OR REPLACE FUNCTION storage.extension(name text) RETURNS text LANGUAGE sql IMMUTABLE AS
$$ SELECT split_part(split_part(name, '/', -1), '.', -1) $$;

-- One folder level: files with their row, sub-folders with null columns, as supabase-js expects.
-- Runs with the caller's rights, so row level security applies.
CREATE OR REPLACE FUNCTION storage.list_objects(bucket text, prefix text, search text, max_rows int, skip int)
RETURNS TABLE (name text, id uuid, updated_at timestamptz, created_at timestamptz, metadata jsonb) LANGUAGE sql STABLE AS $$
  WITH entries AS (
    SELECT substr(o.name, length(prefix) + 1) AS rest, o.* FROM storage.objects o
    WHERE o.bucket_id = bucket AND starts_with(o.name, prefix)
  ), level AS (
    SELECT rest AS name, e.id, e.updated_at, e.created_at, e.metadata FROM entries e WHERE strpos(rest, '/') = 0
    UNION ALL
    SELECT DISTINCT split_part(rest, '/', 1), NULL::uuid, NULL::timestamptz, NULL::timestamptz, NULL::jsonb
    FROM entries WHERE strpos(rest, '/') > 0
  )
  SELECT * FROM level l WHERE search = '' OR strpos(lower(l.name), lower(search)) > 0
  ORDER BY l.name LIMIT max_rows OFFSET skip
$$;
RESET ROLE;

-- PostgREST picks up new tables without a restart.
CREATE OR REPLACE FUNCTION public.pgrst_reload() RETURNS event_trigger LANGUAGE plpgsql AS
$$ BEGIN NOTIFY pgrst, 'reload schema'; END $$;
DROP EVENT TRIGGER IF EXISTS pgrst_reload;
CREATE EVENT TRIGGER pgrst_reload ON ddl_command_end EXECUTE FUNCTION public.pgrst_reload();
REVOKE ALL ON FUNCTION public.pgrst_reload() FROM PUBLIC, anon, authenticated, service_role;
