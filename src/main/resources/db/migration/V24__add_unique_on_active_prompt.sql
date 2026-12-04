ALTER TABLE prompt_template
    ADD COLUMN active_module_name VARCHAR(100) AS (CASE WHEN status = 'ACTIVE' THEN module_name ELSE NULL END) VIRTUAL,
    ADD UNIQUE INDEX idx_one_active_per_module (active_module_name);