-- V1 Baseline Migration Guide for Production (MySQL 8+)
-- Activate production validation with: --spring.profiles.active=prod
-- Before enabling Flyway on an existing production database, configure:
--   spring.flyway.baseline-on-migrate=true
--   spring.flyway.baseline-version=1
-- Keep all subsequent schema changes as versioned SQL scripts (V2__..., V3__...).
SELECT 1;
