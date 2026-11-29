-- Giáo họ / giáo điểm được phép tồn tại độc lập, không cần gắn với một giáo xứ cha.
ALTER TABLE parish
    DROP CONSTRAINT chk_parish_parent_by_type;

ALTER TABLE parish
    ADD CONSTRAINT chk_parish_parent_by_type CHECK (
        (unit_type = 'PARISH' AND parent_parish_id IS NULL)
        OR (unit_type <> 'PARISH' AND (parent_parish_id IS NULL OR parent_parish_id <> id))
    );
