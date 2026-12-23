-- event_session_statistics의 유니크 기준을 (event_id, schedule_id, stat_date)에서
-- (event_id, schedule_id, ticket_type, stat_date)로 바꾼다.
-- ddl-auto=update는 기존 제약을 지우지 않으므로 새 버전을 배포하기 전에 한 번 실행한다. 여러 번 실행해도 안전하다.
DO $$
DECLARE
    old_index RECORD;
BEGIN
    IF to_regclass('public.event_session_statistics') IS NULL THEN
        RETURN;
    END IF;

    -- 제약 이름은 Hibernate가 생성해 환경마다 다르므로 컬럼 구성으로 찾는다
    FOR old_index IN
        SELECT i.indexrelid::regclass AS index_name, c.conname
        FROM pg_index i
        LEFT JOIN pg_constraint c ON c.conindid = i.indexrelid AND c.contype = 'u'
        WHERE i.indrelid = 'public.event_session_statistics'::regclass
          AND i.indisunique
          AND i.indpred IS NULL
          AND (SELECT array_agg(a.attname::text ORDER BY a.attname)
               FROM pg_attribute a
               WHERE a.attrelid = i.indrelid AND a.attnum = ANY (i.indkey))
              = ARRAY['event_id', 'schedule_id', 'stat_date']
    LOOP
        IF old_index.conname IS NOT NULL THEN
            EXECUTE format('ALTER TABLE public.event_session_statistics DROP CONSTRAINT %I', old_index.conname);
        ELSE
            EXECUTE format('DROP INDEX %s', old_index.index_name);
        END IF;
    END LOOP;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'public.event_session_statistics'::regclass
          AND conname = 'uk_event_session_stats_event_schedule_ticket_date'
    ) THEN
        ALTER TABLE public.event_session_statistics
            ADD CONSTRAINT uk_event_session_stats_event_schedule_ticket_date
            UNIQUE (event_id, schedule_id, ticket_type, stat_date);
    END IF;
END $$;
