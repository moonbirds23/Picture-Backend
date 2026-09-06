ALTER TABLE core.picture ADD COLUMN resource_version bigint NOT NULL DEFAULT 1;
CREATE FUNCTION core.bump_picture_version() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  NEW.resource_version=OLD.resource_version+1;
  NEW.updated_at=clock_timestamp();
  RETURN NEW;
END $$;
CREATE TRIGGER picture_resource_version BEFORE UPDATE ON core.picture
FOR EACH ROW EXECUTE FUNCTION core.bump_picture_version();
