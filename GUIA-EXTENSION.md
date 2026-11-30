# GUÍA DE EXTENSIÓN — Agregar `POST /soat/{numero}/anulacion`

Objetivo: anular un SOAT **expedido por error antes de que empiece su vigencia** y reflejarlo en el RVP.
Esta guía es para que lo implementes sin ayuda. Síguela en orden: cada paso deja el proyecto compilando y con pruebas en verde.

> Antes de empezar: lee `README.md` (cómo correr todo), `INCIDENTE.md` §6 (por qué **nunca** se llama al RVP dentro de
> una solicitud HTTP) y revisa `SoatServicio.expedir` y `RegistradorRvp`, que son el patrón a copiar.

---

## 1. Reglas de negocio (decídelas con estas definiciones)

| # | Regla | Respuesta |
|---|---|---|
| A1 | Exige `Authorization` (token de canal) e `Idempotency-Key` (UUID), igual que POST /soat | 401 / 400 |
| A2 | Cuerpo: `{ "motivo": "texto de 5 a 200 caracteres" }` | 400 si falta o es inválido |
| A3 | El número debe existir | 404 `SOAT_NO_ENCONTRADO` |
| A4 | Solo se anula un SOAT con `estado = EXPEDIDO` | 422 `SOAT_NO_ANULABLE` (si está RECHAZADO o ya ANULADO*) |
| A5 | Solo **antes del inicio de vigencia**: fecha de hoy (hora de Colombia, `Clock` inyectado) **<** `inicio_vigencia` | 422 `VIGENCIA_INICIADA` |
| A6 | Si se anula: `estado = ANULADO`, se guarda motivo, fecha y canal | 200 con el SOAT actualizado |
| A7 | El RVP se actualiza **de forma asíncrona** (outbox), respetando el limitador global | — |

\* Repetir la misma solicitud con la **misma** `Idempotency-Key` devuelve 200 con el mismo resultado (no 422).

**Efecto en otras reglas:** "SOAT vigente de Vialtra" solo cuenta filas con `estado = 'EXPEDIDO'`, así que un SOAT ANULADO
deja de bloquear una nueva expedición para esa placa **sin tocar `ReglasSoat`**. El índice parcial
`ix_soat_placa_fin_vigencia` (WHERE estado = 'EXPEDIDO') sigue siendo correcto.

**Qué pasa en el RVP según `estado_registro`:**

| estado_registro al anular | Qué hacer |
|---|---|
| `PENDIENTE` | Puede que el worker ya lo esté registrando. Marca la anulación en el RVP como `PENDIENTE`; el worker de anulación verá si quedó registrado (paso 5) |
| `REGISTRADO` | Anulación en el RVP `PENDIENTE` → `POST /rvp/v1/polizas/{numero}/anulacion` |
| `REVISION_MANUAL` | Anulación en el RVP `PENDIENTE` (el worker confirma si existe); deja un `WARN` para el equipo de operación |

## 2. Base de datos — nueva migración `src/main/resources/db/migration/V3__anulacion.sql`

**Nunca edites V1 ni V2** (Flyway valida el checksum de las migraciones ya aplicadas).

```sql
ALTER TABLE soat DROP CONSTRAINT soat_estado_check;
ALTER TABLE soat ADD CONSTRAINT soat_estado_check CHECK (estado IN ('EXPEDIDO', 'RECHAZADO', 'ANULADO'));

-- El número sigue existiendo en un SOAT anulado
ALTER TABLE soat DROP CONSTRAINT ck_numero_solo_si_expedido;
ALTER TABLE soat ADD CONSTRAINT ck_numero_solo_si_expedido CHECK ((estado = 'RECHAZADO') = (numero IS NULL));

ALTER TABLE soat
    ADD COLUMN anulado_en                 TIMESTAMPTZ,
    ADD COLUMN motivo_anulacion           VARCHAR(200),
    ADD COLUMN canal_anulacion            VARCHAR(20),
    ADD COLUMN anulacion_rvp              VARCHAR(16)
        CHECK (anulacion_rvp IN ('NO_APLICA', 'PENDIENTE', 'ANULADA', 'REVISION_MANUAL')),
    ADD COLUMN anulacion_intentos         INT NOT NULL DEFAULT 0,
    ADD COLUMN anulacion_proximo_intento  TIMESTAMPTZ;

CREATE INDEX ix_soat_anulacion_pendiente ON soat (anulacion_proximo_intento) WHERE anulacion_rvp = 'PENDIENTE';
```

> Verifica el nombre real del CHECK de `estado` con `\d soat` en psql. PostgreSQL lo nombra `soat_estado_check` si no se le dio nombre.

**Idempotencia:** la tabla `idempotencia` tiene PK `(canal, clave)` y la clave es un UUID nuevo por solicitud, así que
puedes reutilizarla. Agrega una columna `operacion VARCHAR(20) NOT NULL DEFAULT 'EXPEDICION'` y guarda `'ANULACION'`, para
que una clave de expedición reutilizada en una anulación responda 422 `IDEMPOTENCY_KEY_REUTILIZADA`.

## 3. Dominio (sin Spring, con pruebas unitarias primero)

Crea `src/main/java/co/vialtra/soat/dominio/ReglasAnulacion.java`, una función pura como `ReglasSoat`:

```java
public enum MotivoNoAnulable { SOAT_NO_ANULABLE, VIGENCIA_INICIADA }

public static Optional<MotivoNoAnulable> validar(String estado, LocalDate inicioVigencia, LocalDate hoy) {
    if (!"EXPEDIDO".equals(estado)) return Optional.of(MotivoNoAnulable.SOAT_NO_ANULABLE);
    if (!hoy.isBefore(inicioVigencia)) return Optional.of(MotivoNoAnulable.VIGENCIA_INICIADA);
    return Optional.empty();
}
```

Pruebas en `src/test/java/co/vialtra/soat/dominio/ReglasAnulacionTest.java` (copia el estilo de `ReglasSoatTest`):
- EXPEDIDO con inicio mañana → anulable.
- EXPEDIDO con inicio **hoy** → `VIGENCIA_INICIADA` (la vigencia empieza a las 00:00 del inicio).
- EXPEDIDO con inicio ayer → `VIGENCIA_INICIADA`.
- RECHAZADO o ANULADO → `SOAT_NO_ANULABLE`.
- Usa la renovación de JRT482 (inicio 2027-01-10) con hoy = 2026-12-15 → anulable.

## 4. Persistencia y servicio

1. `SoatRegistro`: agrega `anuladoEn`, `motivoAnulacion` y `anulacionRvp`. Actualiza `COLUMNAS` y `MAPPER` en `SoatRepositorio`.
2. `SoatRepositorio`:
   - `Optional<SoatRegistro> bloquearPorNumero(String numero)` → `SELECT ... FROM soat WHERE numero = ? FOR UPDATE`.
   - `void anular(String id, String motivo, String canal)` → `UPDATE soat SET estado='ANULADO', anulado_en=now(), motivo_anulacion=?, canal_anulacion=?, anulacion_rvp='PENDIENTE', anulacion_proximo_intento=now() WHERE id=? AND estado='EXPEDIDO'`.
   - Cola: `reclamarAnulacionesPendientes`, `marcarAnulada`, `marcarAnulacionRevisionManual` y `reprogramarAnulacion`, **copiando** `reclamarPendientes`, `marcarRegistrado`, etc. Conserva `FOR UPDATE SKIP LOCKED` y el arriendo.
   - **Importante:** en `reclamarPendientes` (registro) agrega `AND estado = 'EXPEDIDO'` para que el worker de registro no tome SOAT ya anulados.
3. `SoatServicio.anular(String canal, UUID clave, String numero, String motivo)` con `@Transactional`, en este orden (el mismo de `expedir`):
   1. Reservar la clave de idempotencia (si ya existe con el mismo hash, devolver el SOAT tal como está).
   2. `bloquearPorNumero` → si no existe, `SoatNoEncontrado`.
   3. `ReglasAnulacion.validar(estado, inicioVigencia, LocalDate.now(reloj))` → si hay motivo, lanzar una nueva `Excepciones.SoatNoAnulable(motivo)`.
   4. `soats.anular(...)` y log `soat.anulacion numero=... canal=...` (**nunca** el motivo ni datos del tomador).
   5. **No llames al RVP aquí.**

## 5. Integración con el RVP (asíncrona)

1. `ClienteRvp.anular(String numeroPoliza, String motivo)`: copia `registrar`. Usa el mismo token y **pide permiso a `limitador.intentarAdquirir()` antes de cada llamada**. Ruta: `POST /rvp/v1/polizas/{numeroPoliza}/anulacion`, cuerpo `{"motivo": "..."}`.
2. Nuevos resultados en `ResultadoRvp` (o un `ResultadoAnulacionRvp` propio):
   - `202` → `Anulada`
   - `422` → `VigenciaIniciada` → **REVISION_MANUAL** (la vigencia empezó entre la anulación local y el RVP)
   - `429` / `503` / timeout / `401` → los mismos que ya existen (reintentables)
3. `AnuladorRvp` (copia de `RegistradorRvp`, con `@Scheduled` y `@ConditionalOnProperty`):
   - Si `estado_registro = 'REGISTRADO'` → llamar `anular`.
   - Si `estado_registro <> 'REGISTRADO'` → primero `GET /rvp/v1/polizas?numeroPoliza=X` (también consume cuota):
     lista vacía → `anulacion_rvp = 'NO_APLICA'` (nunca quedó registrado); si existe → llamar `anular`.
   - Reintentos con `PoliticaRegistro` (mismo backoff y jitter). Plazo sugerido: antes de `inicio_vigencia`; si no se logra, `REVISION_MANUAL`.
4. Prueba de contrato: agrega a `ContratoRvpTest` un caso que verifique ruta, `Authorization: Bearer`, cuerpo **solo** con `motivo`, y la clasificación de 202 / 422 / 429 / 503. El simulador **ya implementa** la anulación (`RvpSimuladorControlador.anular`).

## 6. API

En `SoatControlador`:

```java
@PostMapping("/soat/{numero}/anulacion")
public SoatDetalleRespuesta anular(@RequestAttribute(FiltroAutenticacionCanal.ATRIBUTO_CANAL) String canal,
                                   @RequestHeader("Idempotency-Key") UUID clave,
                                   @PathVariable String numero,
                                   @Valid @RequestBody SolicitudAnulacionDto cuerpo) { ... }
```

- `SolicitudAnulacionDto(@NotBlank @Size(min = 5, max = 200) String motivo)` en `Dtos`.
- Agrega `anuladoEn` y `estadoAnulacionRvp` a `SoatDetalleRespuesta`.
- En `ManejadorErrores`: `SoatNoAnulable` → 422 con `codigo` = `SOAT_NO_ANULABLE` o `VIGENCIA_INICIADA`.
- El filtro de autenticación ya cubre `/soat/**`: no hay que tocarlo.

## 7. Pruebas de integración (`SoatApiIntegracionTest` o una clase nueva que extienda `BaseIntegracion`)

El reloj de pruebas está fijo en **2026-11-30** (`application-test.yml`). Para tener un SOAT con inicio futuro, expide con
`fechaInicio` = `2026-12-15` (p. ej. NWK604).

- [ ] Anular un SOAT con inicio futuro → 200, `estado=ANULADO`; después, POST /soat de la misma placa vuelve a expedir.
- [ ] Anular un SOAT con inicio hoy (KDM93F sin `fechaInicio`) → 422 `VIGENCIA_INICIADA`.
- [ ] Anular un RECHAZADO (RPS771) → 422 `SOAT_NO_ANULABLE`. Número inexistente → 404. Sin token → 401.
- [ ] La misma `Idempotency-Key` dos veces → mismo resultado, una sola anulación.
- [ ] Con `RegistroRvpIntegracionTest` como modelo: un SOAT REGISTRADO y anulado termina con `anulacion_rvp=ANULADA` (WireMock responde 202).
- [ ] El motivo no aparece en los logs (usa `CapturedOutput` como en `documento_y_celular_..._no_aparecen_en_logs`).

## 8. Lista de verificación final

- [ ] `./mvnw test` en verde (un solo comando).
- [ ] Ninguna llamada al RVP dentro de una transacción ni de una solicitud HTTP.
- [ ] Cada llamada al RVP pasa por `LimitadorRvp`.
- [ ] Ningún dato personal ni el motivo en logs.
- [ ] Migración nueva (V3), sin editar las anteriores.
- [ ] README (sección de endpoints) y DECISIONES.md actualizados con las decisiones que tomaste.
- [ ] Commits pequeños: migración → dominio + pruebas → servicio/API → worker RVP + contrato.

**Fuera de alcance:** el reembolso al tomador lo gestiona el canal que cobró; este endpoint solo deja el SOAT anulado y el RVP actualizado.
