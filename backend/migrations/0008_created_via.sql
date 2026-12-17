-- Records whether an expense was added in the app or by an AI assistant through the
-- Claude connector, so the app can mark AI-added expenses. Existing rows are app rows.
ALTER TABLE transactions ADD COLUMN created_via TEXT NOT NULL DEFAULT 'APP' CHECK(created_via IN ('APP','AI'));
