-- V009__migrate_roles_to_array_column.sql
-- Moving to Spring Data R2DBC drops JPA and its @ElementCollection support, which is what
-- backed the user_roles join table. R2DBC has no relationship-mapping annotations at all, so
-- roles now live directly on the users row as a native array and are read back with a single
-- query instead of a join.

ALTER TABLE users ADD COLUMN roles VARCHAR(20)[] NOT NULL DEFAULT '{}';

UPDATE users u
SET roles = (
  SELECT array_agg(ur.role)
  FROM user_roles ur
  WHERE ur.owner_id = u.id
)
WHERE EXISTS (SELECT 1 FROM user_roles ur WHERE ur.owner_id = u.id);

DROP TABLE user_roles;
