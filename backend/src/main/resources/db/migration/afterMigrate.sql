-- Flyway runs this on every start, before Spring Modulith resumes pending events.
-- Modulith 2.2 skips events already in RESUBMITTED, so one interrupted there would never finish.
UPDATE event_publication SET status = 'FAILED' WHERE status = 'RESUBMITTED';

-- When the application connects with a role other than the one that migrates, that role may read
-- and write data but not change the schema or the migration history. Runs again after every
-- migration, so new tables are covered. Locally and in CI both roles are the same.
DO $do$
DECLARE
  app_role text := trim($role$ ${app_role} $role$);
BEGIN
  IF app_role = '' OR app_role = current_user THEN
    RETURN;
  END IF;
  IF app_role !~ '^[a-z_][a-z0-9_]{0,62}$' THEN
    RAISE EXCEPTION 'The application role name is not a plain PostgreSQL identifier';
  END IF;
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = app_role) THEN
    RAISE EXCEPTION 'The application role % does not exist', app_role;
  END IF;
  -- Neon revokes CONNECT from PUBLIC on the databases it creates.
  EXECUTE format('GRANT CONNECT ON DATABASE %I TO %I', current_database(), app_role);
  EXECUTE format('GRANT USAGE ON SCHEMA public TO %I', app_role);
  EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO %I', app_role);
  EXECUTE format('GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO %I', app_role);
  EXECUTE format('REVOKE ALL ON flyway_schema_history FROM %I', app_role);
  -- GRANT only warns when the migration role may not grant, so the result is checked.
  IF NOT has_database_privilege(app_role, current_database(), 'CONNECT') THEN
    RAISE EXCEPTION 'The application role % cannot connect to this database', app_role;
  END IF;
END $do$;
