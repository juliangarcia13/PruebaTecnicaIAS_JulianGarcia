# soat-service — Servicio de SOAT de Vialtra Seguros

Cotiza y expide el SOAT con su vigencia y tarifa, y lo registra en el Registro Vehicular de Pólizas (RVP) de forma
asíncrona, respetando el límite de 4 solicitudes/s. Reemplaza a soat-legacy (ver [INCIDENTE.md](INCIDENTE.md)).

| Documento | Contenido |
|---|---|
| [DECISIONES.md](DECISIONES.md) | Supuestos, decisiones con alternativas y lo que quedó fuera |
| [INCIDENTE.md](INCIDENTE.md) | Cronología, hipótesis descartadas, causa raíz, impacto y prevención |
| [RIESGOS.md](RIESGOS.md) | Riesgos técnicos con probabilidad, impacto y mitigación |
| [GUIA-EXTENSION.md](GUIA-EXTENSION.md) | Cómo agregar `POST /soat/{numero}/anulacion` |

## Arquitectura

```
 Canales (app, web, estaciones, portal)           Token de canal + Idempotency-Key
                │
          ┌─────▼─────┐   round-robin, sin afinidad
          │   nginx   │
          └─┬───┬───┬─┘
       soat1  soat2  soat3          (Spring Boot 3.3 / Java 21; cualquiera puede reiniciarse)
          │     │     │
          │  GET cotización ──► solo datos locales (tarifas en caché + índice por placa). NUNCA llama al RVP
          │  POST /soat ──────► 1 transacción: idempotencia + bloqueo de placa + liquidación + consecutivo
          │                      + INSERT soat (estado_registro = PENDIENTE)  ──► responde 201 sin esperar al RVP
          ▼
     ┌──────────────┐  tabla soat = outbox (índice parcial PENDIENTE)
     │ PostgreSQL 16│  tabla idempotencia · consecutivo_soat · rvp_limite (limitador global)
     └──────┬───────┘
            │  RegistradorRvp (en las 3 instancias): FOR UPDATE SKIP LOCKED + arriendo de 30 s
            │  └─► LimitadorRvp (1 permiso cada 333 ms entre TODAS las instancias) ─► ClienteRvp (token reutilizado)
            ▼
     RVP (Conecta Tránsito) — localmente: simulador co.vialtra.rvpsim (mismo jar, otro proceso)
```

Paquetes (`src/main/java/co/vialtra/soat`):

| Paquete | Responsabilidad |
|---|---|
| `dominio` | Reglas puras de la sección 4.3 (`ReglasSoat`, `Montos`): sin Spring ni base de datos |
| `servicio` | Casos de uso: cotizar, expedir (transacción) y consultar |
| `api` | Controlador, DTO validados y traducción de errores (sin eco de datos sensibles) |
| `persistencia` | Repositorios JDBC (`JdbcClient`) con SQL explícito |
| `rvp` | Cliente, limitador global, política de reintentos y worker de registro |
| `seguridad` | Filtro de token de canal, cifrado AES-256-GCM y HMAC |
| `tarifa` | Caché en memoria de las tarifas |
| `semilla` | Datos semilla de la sección 4.1 (documentos cifrados) |
| `co.vialtra.rvpsim` | Simulador del RVP (proceso aparte) |

## Requisitos

- **JDK 21** (`JAVA_HOME` debe apuntar a él; en esta máquina: `C:\Program Files\Java\jdk-21.0.10`)
- **Docker Desktop** (solo para el entorno completo y la prueba de carga; **las pruebas no lo necesitan**)
- Maven no hace falta: se usa el wrapper `mvnw`.

## Probar (un solo comando)

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21.0.10"; .\mvnw.cmd test
```

En Git Bash, Linux o macOS: `./mvnw test`.

Corre **58 pruebas** (≈ 2 min la primera vez) sobre un **PostgreSQL real embebido** (binario descargado por Maven, sin Docker):

| Clase | Tipo | Qué cubre |
|---|---|---|
| `ReglasSoatTest` | Unitarias (23) | Cada regla de 4.3 con los datos semilla y la fecha controlada: vigencia, renovación anticipada, cambio a tarifa 2027, antigüedad, redondeos y rechazos |
| `SoatApiIntegracionTest` | Integración (13) | Los 3 endpoints, 400/401/404, idempotencia (también concurrente), bloqueo por placa, cifrado en BD y ausencia de PII en logs |
| `ContratoRvpTest` | **Contrato** (12) | Lo que enviamos al RVP cumple la sección 4.2 (rutas, encabezados, campos exactos, formatos) y la clasificación de 201/409/422/429/503/401/timeout |
| `PoliticaRegistroTest` | Unitarias (6) | Backoff, jitter, 429 sin contar intento, plazo de 24 h y REVISION_MANUAL |
| `RegistroRvpIntegracionTest` | Integración (4) | Worker de punta a punta con WireMock: registro, 503 que sí registró → 409 → REGISTRADO, superposición, 429 |

> **Windows:** si `%TEMP%` es una ruta corta (`C:\Users\ADMINI~1\...`), Java no puede crear el socket Unix interno de NIO
> y Tomcat no arranca ("Unable to establish loopback connection"). El `pom.xml` ya lo corrige en las pruebas con
> `-Djdk.net.unixdomain.tmpdir`. Para ejecutar el jar localmente en esa máquina, agrega la misma opción.

## Ejecutar el entorno completo (3 instancias + balanceador + simulador del RVP)

```powershell
Copy-Item .env.example .env   # y reemplaza los valores (claves: openssl rand -base64 32)
```

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21.0.10"; .\mvnw.cmd -DskipTests package
```

```powershell
docker compose up -d --build
```

- Servicio (por el balanceador): `http://localhost:8088` (se cambia con `SOAT_PUERTO`)
- Simulador del RVP: `http://localhost:8090` (`GET /sim/estadisticas`, `PUT /sim/configuracion`)
- Si recreas solo las instancias, reinicia también el balanceador (`docker compose restart lb`, ver R-13).

### Variables de entorno

| Variable | Uso |
|---|---|
| `SOAT_DB_URL`, `SOAT_DB_USER`, `SOAT_DB_PASSWORD` | Conexión a PostgreSQL |
| `SOAT_TOKENS_CANAL` | `canal=token,...` (app, web, estaciones, portal); tokens de 16+ caracteres |
| `SOAT_CLAVE_CIFRADO` | 32 bytes en Base64: AES-256-GCM de documento y celular |
| `SOAT_CLAVE_HMAC` | 32+ bytes en Base64: huella de la solicitud para la idempotencia |
| `RVP_URL`, `RVP_CLIENT_ID`, `RVP_CLIENT_SECRET` | RVP (o simulador) |
| `RVP_LIMITE_POR_SEGUNDO` | Por defecto 3 (margen bajo el 4/s contractual) |
| `RVP_REGISTRO_HABILITADO` | Activa el worker de registro (por defecto `true`) |
| `SOAT_RELOJ_FIJO` | **Solo demos y pruebas**: fija la fecha de negocio, p. ej. `2026-12-10T08:00:00-05:00` |
| `RVPSIM_*` | Latencia, probabilidad de 503 (antes y después de registrar), límite, ver `rvpsim.yml` |

Sin las variables obligatorias el servicio **no arranca** (no hay secretos por defecto).

## Endpoints

Todos exigen `Authorization: Bearer <token del canal>`.

```bash
# Cotización (no escribe nada)
curl -H "Authorization: Bearer $TOKEN" "http://localhost:8088/vehiculos/KDM93F/cotizacion-soat?fechaInicio=2026-12-01"

# Expedición
curl -X POST http://localhost:8088/soat -H "Authorization: Bearer $TOKEN" \
  -H "Idempotency-Key: 3f1c2b9e-1111-4a2b-9c3d-000000000001" -H "Content-Type: application/json" \
  -d '{"placa":"KDM93F","tomador":{"tipoDocumento":"CC","documento":"1094338120","nombre":"Yeison Andrés Mosquera Lara","celular":"3204417785","correo":"yeison@correo.com"}}'

# Consulta (estadoRegistro pasa de PENDIENTE a REGISTRADO, con registroId)
curl -H "Authorization: Bearer $TOKEN" http://localhost:8088/soat/VS26000214877
```

| Endpoint | Respuestas |
|---|---|
| `POST /soat` | 201 (EXPEDIDO o RECHAZADO; repetir con la misma clave devuelve lo mismo) · 400 · 401 · 404 · 422 `IDEMPOTENCY_KEY_REUTILIZADA` |
| `GET /soat/{numero}` | 200 (documento enmascarado, `estadoRegistro`, `registroId`) · 401 · 404 |
| `GET /vehiculos/{placa}/cotizacion-soat` | 200 · 400 (fecha mal formada) · 401 · 404 |

Motivos de rechazo: `MATRICULA_CANCELADA`, `SOAT_VIGENTE`, `FECHA_INICIO_INVALIDA`, `TARIFA_NO_ENCONTRADA` (supuesto S-04).

## Prueba de carga (verificación no funcional)

Script: [carga/pico.js](carga/pico.js) (k6). Ejecuta **a la vez** el pico del portal (600 cotizaciones/min con hasta 30
conexiones en paralelo) y el de fin de mes (120 expediciones/min), con umbrales que hacen fallar la prueba si no se cumplen.

```powershell
docker run --rm --network pruebatecnica_default -v "${PWD}/carga:/scripts" -e BASE_URL=http://lb -e TOKEN_PORTAL=<token> -e TOKEN_ESTACIONES=<token> -e DURACION=2m grafana/k6:0.54.0 run --summary-export=/scripts/resultados/resumen.json /scripts/pico.js
```

**Resultado (30/11/2026 11:20, 2 min, 1.442 solicitudes):**

| Endpoint | Meta p95 | p50 | p95 | p99 | Máx. | Errores |
|---|---|---|---|---|---|---|
| `GET /vehiculos/{placa}/cotizacion-soat` (600/min) | ≤ 300 ms | 6,1 ms | **9,5 ms** | 18,4 ms | 75 ms | 0 % |
| `POST /soat` (120/min) | ≤ 800 ms | 14,0 ms | **23,6 ms** | 40,6 ms | 574 ms | 0 % |

Durante la prueba el simulador del RVP registró **0 rechazos 429** y CPU < 2 % por instancia.

**Condiciones y límites de la medición:** una sola máquina (8 CPU, 16 GB) con Docker Desktop. 3 instancias + nginx +
PostgreSQL 16 en contenedores. BD con los datos semilla (no 14,6 M filas). 7 placas, así que la mayoría de expediciones
terminan rechazadas por SOAT_VIGENTE (recorren la misma transacción, pero sin consecutivo). Ver R-14 en RIESGOS.md.
