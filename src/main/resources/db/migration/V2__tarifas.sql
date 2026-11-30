-- Tarifas 2026 y 2027 (sección 4.1). Las de 2027 se publicaron el 2026-11-06.
INSERT INTO tarifa (id, anio, clase, cilindraje_desde, cilindraje_hasta, antiguedad_desde, antiguedad_hasta, prima, tasa_registro) VALUES
('TF-26-1', 2026, 'MOTO',      0,    199,  0,  NULL, 312400, 1900),
('TF-26-2', 2026, 'MOTO',      200,  NULL, 0,  NULL, 498600, 1900),
('TF-26-3', 2026, 'AUTOMOVIL', 0,    1499, 0,  9,    426800, 1900),
('TF-26-4', 2026, 'AUTOMOVIL', 0,    1499, 10, NULL, 518200, 1900),
('TF-26-5', 2026, 'AUTOMOVIL', 1500, NULL, 0,  NULL, 612400, 1900),
('TF-27-1', 2027, 'MOTO',      0,    199,  0,  NULL, 331200, 2000),
('TF-27-2', 2027, 'MOTO',      200,  NULL, 0,  NULL, 528500, 2000),
('TF-27-3', 2027, 'AUTOMOVIL', 0,    1499, 0,  9,    452400, 2000),
('TF-27-4', 2027, 'AUTOMOVIL', 0,    1499, 10, NULL, 549300, 2000),
('TF-27-5', 2027, 'AUTOMOVIL', 1500, NULL, 0,  NULL, 649100, 2000);
