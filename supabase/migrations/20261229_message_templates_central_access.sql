-- Read-only access for active central message templates (public.message_templates).
-- Safe & non-destructive: does NOT modify, overwrite, or delete any existing template rows.
-- Required because pre-login OTP/welcome flows and the Android client read active templates via anon/authenticated roles.

ALTER TABLE public.message_templates ENABLE ROW LEVEL SECURITY;

REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLE public.message_templates FROM anon, authenticated;
GRANT SELECT ON TABLE public.message_templates TO anon, authenticated;

DROP POLICY IF EXISTS message_templates_public_read_active ON public.message_templates;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'message_templates'
          AND column_name = 'is_active'
    ) THEN
        EXECUTE $policy$
            CREATE POLICY message_templates_public_read_active
            ON public.message_templates
            FOR SELECT
            TO anon, authenticated
            USING (is_active = true)
        $policy$;
    ELSIF EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'message_templates'
          AND column_name = 'enabled'
    ) THEN
        EXECUTE $policy$
            CREATE POLICY message_templates_public_read_active
            ON public.message_templates
            FOR SELECT
            TO anon, authenticated
            USING (enabled = true)
        $policy$;
    ELSE
        EXECUTE $policy$
            CREATE POLICY message_templates_public_read_active
            ON public.message_templates
            FOR SELECT
            TO anon, authenticated
            USING (true)
        $policy$;
    END IF;
END $$;
