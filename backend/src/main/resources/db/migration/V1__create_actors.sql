CREATE TABLE actors (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    role text NOT NULL CHECK (role IN ('CUSTOMER','RESTAURANT','RIDER','ADMIN')),
    created_at timestamptz NOT NULL DEFAULT now()
);
