-- Esquema del servicio de SOAT. Montos en pesos enteros (BIGINT). Fechas de vigencia como DATE (hora de Colombia).

CREATE TABLE tarifa (
    id                VARCHAR(20) PRIMARY KEY,
    anio              SMALLINT    NOT NULL,
    clase             VARCHAR(12) NOT NULL CHECK (clase IN ('MOTO', 'AUTOMOVIL')),
    cilindraje_desde  INT,
    cilindraje_hasta  INT,
    antiguedad_desde  INT,
    antiguedad_hasta  INT,
    prima             BIGINT      NOT NULL CHECK (prima >= 0),
    tasa_registro     BIGINT      NOT NULL CHECK (tasa_registro >= 0)
);

CREATE TABLE vehiculo (
    placa              VARCHAR(6)   PRIMARY KEY,
    clase              VARCHAR(12)  NOT NULL CHECK (clase IN ('MOTO', 'AUTOMOVIL')),
    cilindraje         INT,
    modelo             SMALLINT     NOT NULL,
    combustible        VARCHAR(20)  NOT NULL,
    propietario        VARCHAR(200) NOT NULL,
    tipo_doc           VARCHAR(3)   NOT NULL,
    documento_cifrado  TEXT         NOT NULL,           -- AES-256-GCM (dato sensible)
    estado_matricula   VARCHAR(12)  NOT NULL CHECK (estado_matricula IN ('ACTIVA', 'CANCELADA'))
);

CREATE TABLE soat (
    id                        VARCHAR(36)  PRIMARY KEY,
    numero                    VARCHAR(13)  UNIQUE,      -- nulo si se rechaza
    placa                     VARCHAR(6)   NOT NULL REFERENCES vehiculo (placa),
    tipo_doc                  VARCHAR(3)   NOT NULL CHECK (tipo_doc IN ('CC', 'CE', 'NIT', 'PA')),
    documento_cifrado         TEXT         NOT NULL,    -- AES-256-GCM
    tomador                   VARCHAR(200) NOT NULL,    -- nombre: no se registra en logs
    celular_cifrado           TEXT,                     -- AES-256-GCM
    correo                    VARCHAR(254),
    fecha_expedicion          DATE         NOT NULL,
    inicio_vigencia           DATE,
    fin_vigencia              DATE,
    anio_tarifa               SMALLINT,
    prima                     BIGINT       NOT NULL,
    contribucion              BIGINT       NOT NULL,
    tasa_registro             BIGINT       NOT NULL,
    total                     BIGINT       NOT NULL,
    estado                    VARCHAR(10)  NOT NULL CHECK (estado IN ('EXPEDIDO', 'RECHAZADO')),
    motivo_rechazo            VARCHAR(30),
    estado_registro           VARCHAR(16)  NOT NULL
        CHECK (estado_registro IN ('NO_APLICA', 'PENDIENTE', 'REGISTRADO', 'REVISION_MANUAL')),
    registro_id               VARCHAR(40),
    registro_intentos         INT          NOT NULL DEFAULT 0,
    registro_proximo_intento  TIMESTAMPTZ,
    registro_detalle          VARCHAR(200),             -- código de error del RVP, nunca datos personales
    canal                     VARCHAR(20)  NOT NULL,
    creado_en                 TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_numero_solo_si_expedido CHECK ((estado = 'EXPEDIDO') = (numero IS NOT NULL))
);

-- SOAT vigente de Vialtra por placa (índice parcial: solo EXPEDIDO; 14,6 M filas en producción)
CREATE INDEX ix_soat_placa_fin_vigencia ON soat (placa, fin_vigencia DESC) WHERE estado = 'EXPEDIDO';
-- Cola de registro en el RVP (outbox sobre la propia tabla): solo las filas pendientes
CREATE INDEX ix_soat_registro_pendiente ON soat (registro_proximo_intento) WHERE estado_registro = 'PENDIENTE';

-- Idempotencia compartida por las 3 instancias (soat-legacy la tenía en memoria local)
CREATE TABLE idempotencia (
    canal           VARCHAR(20) NOT NULL,
    clave           UUID        NOT NULL,
    hash_solicitud  CHAR(64)    NOT NULL,              -- HMAC-SHA256 del cuerpo (no reversible sin la clave)
    -- La clave se reserva antes de insertar el SOAT (mismo id, misma transacción): FK diferida al commit
    soat_id         VARCHAR(36) NOT NULL REFERENCES soat (id) DEFERRABLE INITIALLY DEFERRED,
    creado_en       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (canal, clave)
);

-- Consecutivo del número del SOAT por año de expedición (sin huecos: se toma dentro de la transacción)
CREATE TABLE consecutivo_soat (
    anio    SMALLINT PRIMARY KEY,
    ultimo  BIGINT   NOT NULL
);

-- Limitador global de llamadas al RVP (4/s para toda Vialtra, todas las instancias): espaciado mínimo entre
-- permisos medido con el reloj de la base de datos (un solo reloj para las 3 instancias)
CREATE TABLE rvp_limite (
    id              SMALLINT    PRIMARY KEY,
    ultimo_permiso  TIMESTAMPTZ NOT NULL
);
INSERT INTO rvp_limite (id, ultimo_permiso) VALUES (1, 'epoch');
