ALTER TABLE actors
    ADD COLUMN email text UNIQUE,
    ADD COLUMN password_hash text,
    ADD COLUMN lat double precision CHECK (lat BETWEEN -90 AND 90),
    ADD COLUMN lng double precision CHECK (lng BETWEEN -180 AND 180),
    ADD COLUMN capacity integer CHECK (capacity BETWEEN 1 AND 100),
    ADD CONSTRAINT credential_pair CHECK ((email IS NULL) = (password_hash IS NULL));
