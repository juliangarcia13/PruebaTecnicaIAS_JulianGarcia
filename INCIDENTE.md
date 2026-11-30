# INCIDENTE — Falla de soat-legacy del 30 de noviembre de 2026

Fuente: los 40 líneas de logs y métricas de la sección 4.1 del enunciado (hora de Colombia).

## 1. Resumen

El 30/11 a las 09:00 el portal empresarial de Leasing Cordillera empezó a cotizar 41.000 placas (≈ 600 cotizaciones/min).
Desde la versión **3.5.0** (desplegada el 27/11) **cada cotización llamaba en línea al RVP**, con **token nuevo por llamada** y
**hasta 3 reintentos inmediatos** ante 429/503. Esa carga (24–40 solicitudes/s) superó entre 6 y 10 veces el límite
contractual del RVP (**4/s para toda Vialtra**). El RVP rechazó sin procesar el 81–90 % de las llamadas y, como el
**registro de los SOAT expedidos también era síncrono y compartía esa cuota**, 4.380 SOAT cobrados quedaron sin
registrar (`estadoRegistro=ERROR`, sin reintento). Con la **idempotencia en memoria local** de cada instancia, los reenvíos
del canal crearon 214 placas con dos números. Además, el log del cuerpo de la solicitud expuso datos personales.

## 2. Cronología

| Hora | Evento | Evidencia (línea de log) |
|---|---|---|
| 27/11 20:00 | Despliegue 3.4.2 → **3.5.0**: la cotización consulta en el RVP si la placa tiene SOAT de otra aseguradora; reintento inmediato ante 429/503 hasta 3; **log del cuerpo de la solicitud** | `deploy ... notas=` |
| 27/11 20:00 | Configuración: `registro_rvp=en_la_solicitud`, `rvp.token=por_llamada`, `rvp.reintentos=3`, `idempotencia=memoria_local`, 3 instancias | `app instancias=v1,v2,v3 ...` |
| 30/11 08:00 | Línea base sana: 3 cot/min, 6 exp/min, `rvp_sol_s=0.6`, 0 % de 429, 0 % de 5xx | `metricas 08:00` |
| 08:14 | Una cotización ya hace **2 llamadas al RVP** (token + consulta); una expedición, 2 (token + registro) | `rvp_llamadas=2` |
| 08:40 | Pico de fin de mes en estaciones: 38 exp/min | `canal` |
| **09:00** | **Disparador**: Leasing Cordillera cotiza 41.000 placas con 30 consultas en paralelo y **repite las que vuelven con advertencia** | `canal 09:00` |
| 09:01 | Primeros 429 en `/token` y en `/polizas?placa=` (límite 4/s) | `WARN rvp 09:01:12/13` |
| 09:05 | 598 cot/min, **23,8 solicitudes/s al RVP**, **81 % de 429**, p95 cotización 2.700 ms, 4 % de 5xx; CPU app 31 %, CPU BD 17 % | `metricas 09:05` |
| 09:06 | El 97 % de las cotizaciones vienen del portal empresarial | `canal 09:06` |
| 09:08 | Una cotización hace **6 llamadas** al RVP y devuelve `RVP_NO_DISPONIBLE` (que el portal repite) | `rvp_llamadas=6` |
| 09:11 | **Registro de un SOAT expedido falla por 429**, reintentos agotados; se responde 201 con `estadoRegistro=ERROR` | `ERROR rvp ... JLW205` |
| 09:14:02 | El RVP **sí registra** VS26000431187 (MTU84E) en la instancia v1… | conciliación 09:52 |
| 09:14:03 | …pero la solicitud tarda > 4 s y **el canal corta** | `cliente cerró la conexión dur_ms=4000 inst=v1` |
| 09:14:08 | El canal **reenvía con la misma Idempotency-Key** y el balanceador lo manda a **v3**, que no conoce la clave (memoria local) | `reenvío del canal ... inst=v3` |
| 09:14:10 | v3 expide **otro número** (VS26000431195); el RVP lo rechaza por **SUPERPOSICION_VIGENCIA** con el …187; al tomador se le entrega el …195, que no está en el RVP | `422 SUPERPOSICION_VIGENCIA` |
| 09:17 | Log DEBUG con **documento, nombre, celular y correo** de una tomadora | `DEBUG http cuerpo` |
| 09:20 | 604 cot/min, 26,1/s al RVP, 84 % de 429, 6 % de 5xx | `metricas 09:20` |
| 09:28 | **Mitigación 1**: escalar 3 → 6 instancias y subir el timeout del RVP 3 s → 6 s | `ops 09:28` |
| 09:35 | **Empeora**: 39,5/s al RVP, 90 % de 429, p95 cotización 4.200 ms (> corte de 4 s del canal), 11 % de 5xx; CPU app **baja** a 22 % | `metricas 09:35` |
| 09:41 | Consultas SQL en 2–3 ms | `sql dur_ms=3`, `dur_ms=2` |
| 09:44 | Una cotización hace **8 llamadas** al RVP | `rvp_llamadas=8` |
| 09:50 | Conecta Tránsito: **RVP normal**, p95 470 ms de su lado; Vialtra supera 4/s desde las 09:01 y **lo excedente se rechaza sin procesar** | `ops 09:50` |
| 10:05 | 607 cot/min, 40,2/s al RVP, 90 % de 429, **13 % de 5xx** | `metricas 10:05` |
| 10:12 | 1.120 solicitudes de estaciones reenviadas por corte a los 4 s | `canal 10:12` |
| 10:20 | Se desactiva el log del cuerpo (≈ 2,5 días expuesto) | `ops 10:20` |
| 10:35 / 10:48 | Inmovilización de MTU84E en Cali (INC-4471); **312 reclamos** por certificados que no aparecen en el RVP (INC-4478) | `soporte` |
| **11:00** | **Mitigación efectiva**: se pausa el portal (16.200 de 41.000 cotizadas sin advertencia) | `ops 11:00` |
| 11:10 | Todo vuelve a la normalidad **con 49 exp/min**: 3,1/s al RVP, 0 % de 429, 0 % de 5xx | `metricas 11:10` |
| 11:25 | Se vuelve a 3 instancias y 3 s de timeout; se mantiene 3.5.0 | `ops 11:25` |
| 12:30 | Balance: **4.380 SOAT con ERROR sin reintento**; **214 placas con dos números** | `ops 12:30` |
| 12:45 | Leasing Cordillera pide reanudar el 01/12 a las 08:00 las 24.800 cotizaciones pendientes y luego expedir diciembre | `ops 12:45` |

## 3. Hipótesis descartadas

| # | Hipótesis | Evidencia que la descarta |
|---|---|---|
| H1 | El RVP estaba caído o lento | `rvp_p95_ms` estable en 510–540 ms todo el día, igual que a las 08:00. Conecta Tránsito confirma operación normal (p95 470 ms) y que los 429 son **rechazos de cuota sin procesar**. |
| H2 | La base de datos era el cuello de botella | `cpu_db` ≤ 19 %; consultas de 2–3 ms (09:41) gracias a los índices por placa. |
| H3 | Faltaba capacidad en la aplicación (CPU/instancias) | `cpu_app` ≤ 36 %. Escalar a 6 instancias **bajó** la CPU (22 %) y **subió** los errores (6 % → 11–13 %) y las llamadas al RVP (26 → 40/s): más instancias = más clientes del RVP sin coordinación. |
| H4 | El timeout del RVP (3 s) era muy corto | Subirlo a 6 s llevó el p95 de cotización a 4.200–4.300 ms, **por encima del corte de 4 s del canal**: más reenvíos (1.120) y más carga. El RVP no estaba lento; estaba rechazando por cuota. |
| H5 | El pico de fin de mes de estaciones (38–52 exp/min) | A las 11:10, con 49 exp/min y el portal en pausa, 0 % de 429 y 0 % de 5xx: las expediciones solas caben en la cuota. |
| H6 | El volumen de Leasing Cordillera es excesivo en sí | 600 cot/min es un requisito explícito (p95 ≤ 300 ms). Es el **disparador**, no la causa: con cotización local ese volumen no toca el RVP. |

## 4. Causa raíz

**La versión 3.5.0 acopló la cotización, un endpoint de alto volumen y sin efectos, a un sistema externo con una cuota
global de 4 solicitudes/s, sin control de esa cuota.** Con 10 cotizaciones/s, cada una con token propio (2 llamadas) y
reintentos inmediatos (hasta 8 llamadas), la demanda fue de 24–40 solicitudes/s. El registro de los SOAT, que también era
síncrono y usaba la misma cuota, perdió la competencia. Los fallos de registro se marcaron como `ERROR` final, sin cola de
reintento. El plazo de 24 h y las inmovilizaciones convirtieron un problema de rendimiento en un problema legal y de
clientes.

Cadena de "por qué":
1. ¿Por qué hubo SOAT sin registrar? Porque el registro recibió 429 y no se reintentó después.
2. ¿Por qué 429? Porque Vialtra pidió 24–40/s contra un límite de 4/s.
3. ¿Por qué tantas solicitudes? Porque cada cotización llamaba al RVP (token por llamada + consulta + reintentos inmediatos) y el portal hizo 10 cotizaciones/s (y repetía las advertencias).
4. ¿Por qué no se contuvo? Porque no había un limitador global ni prioridad para el registro; cada instancia llamaba por su cuenta (escalar lo empeoró).
5. ¿Por qué no se recuperó solo? Porque el registro estaba en la solicitud HTTP (no en una cola durable) y `ERROR` era terminal.

**Fallas contribuyentes**
- **Idempotencia en memoria local** con 3 instancias sin afinidad → reenvíos expidieron un segundo número (214 placas).
- **Timeout del canal (4 s) < latencia de la solicitud** (registro síncrono con RVP de p99 8 s) → reenvíos.
- **Log del cuerpo** con datos sensibles (Ley 1581) entre el 27/11 20:00 y el 30/11 10:20.

## 5. Impacto

- **4.380 SOAT** expedidos y cobrados entre 09:01 y 11:00 **no registrados en el RVP**: invisibles para las autoridades; riesgo de inmovilización (INC-4471) y de incumplir el plazo de 24 h.
- **214 placas con dos números**: uno registrado y otro (el entregado al tomador) no registrado.
- **312 reclamos** (INC-4478) y al menos una **inmovilización** (MTU84E, Cali).
- Hasta **13 % de errores 5xx**; p95 de cotización de 4,3 s y de expedición de 4,0 s (requisitos: 300 ms y 800 ms).
- **1.120 reenvíos** de estaciones aliadas por corte a los 4 s.
- Cotizaciones con advertencia `RVP_NO_DISPONIBLE`: el cliente corporativo recibió información incompleta; **24.800 placas pendientes**.
- **Exposición de datos personales** en logs durante ≈ 2,5 días (posible incidente reportable ante la SIC).

## 6. Cómo lo previene esta solución

| Causa o falla | Cambio en la solución | Dónde se ve | Prueba |
|---|---|---|---|
| Cotización llama al RVP | La cotización usa **solo datos locales** (tarifas en caché + índice por placa). Cero llamadas al RVP | `SoatServicio.cotizar`, `CacheTarifas` | `cotizacion_liquida_sin_escribir_nada`; carga: p95 9,5 ms a 600/min |
| Registro síncrono en la solicitud | **Outbox**: el SOAT queda `PENDIENTE` en la misma transacción; un worker lo registra después. POST /soat responde sin esperar al RVP | `SoatServicio.expedir`, `RegistradorRvp` | `expide_..._queda_pendiente_de_registro`; carga: p95 23,6 ms |
| Sin control de la cuota de 4/s | **Limitador global en PostgreSQL** compartido por las 3 instancias (1 permiso cada 333 ms ⇒ ≤ 4 en cualquier segundo). Escalar instancias no aumenta las llamadas | `LimitadorRvpPostgres` | `sin_cupo_no_se_llama_al_rvp`; simulador: 0 rechazos 429 en la carga |
| Token por llamada | Token **reutilizado** hasta 60 s antes de vencer (900 s) | `ClienteRvp.renovarToken` | `el_token_se_reutiliza_entre_registros` |
| Reintento inmediato ante 429 | **Backoff exponencial con jitter**; 429 respeta `Retry-After` y no cuenta como intento | `PoliticaRegistro` | `PoliticaRegistroTest` |
| `ERROR` terminal | Reintentos **hasta el plazo de 24 h**; luego `REVISION_MANUAL` con alerta en log `WARN` | `PoliticaRegistro`, `RegistradorRvp` | `plazo_de_24_horas_vencido_va_a_revision_manual` |
| 503 o timeout después de registrar | Reintento con el **mismo numeroPoliza**; `409 POLIZA_DUPLICADA` se toma como **REGISTRADO** con su `registroId` | `PoliticaRegistro`, `ClienteRvp` | `tras_503_que_si_registro_el_reintento_recibe_409...` |
| Idempotencia en memoria local | **Tabla `idempotencia` en BD**, escrita en la misma transacción del SOAT; un reenvío concurrente espera el bloqueo y recibe el mismo resultado | `IdempotenciaRepositorio` | `reenvios_concurrentes_con_la_misma_clave_producen_un_solo_soat` |
| Dos solicitudes de la misma placa | `SELECT … FOR UPDATE` sobre el vehículo: la segunda ve el SOAT de la primera (SOAT_VIGENTE) | `VehiculoRepositorio.bloquear` | `solicitudes_concurrentes_de_la_misma_placa...` |
| Solicitud > corte de 4 s del canal | Sin llamadas externas en la solicitud: POST /soat ≈ 24 ms (p95) | — | prueba de carga |
| Log del cuerpo con datos personales | Nunca se registra el cuerpo; `toString()` enmascarado; errores sin eco de valores; documento y celular cifrados (AES-256-GCM); al RVP solo los campos del contrato | `ManejadorErrores`, `CifradorDatos`, `SolicitudRegistroRvp` | `documento_y_celular_se_guardan_cifrados_y_no_aparecen_en_logs`, `solicitud_de_registro_cumple_el_contrato` |

Con esta solución, las 24.800 cotizaciones pendientes no consumen cuota del RVP. Las ≈ 41.000 expediciones de la flota se
registran a 3/s, es decir ≈ 3,8 h de cola en el peor caso, dentro del plazo de 24 h (ver R-02 en RIESGOS.md).

## 7. Acciones pendientes fuera del código (recomendadas)

1. **Reprocesar los 4.380 SOAT en ERROR**: cargarlos como `PENDIENTE` para que el worker los registre (el 409 evita duplicados).
2. **214 placas con dos números**: consultar `GET /rvp/v1/polizas?placa=`; conservar el número registrado, reexpedir el certificado al tomador con ese número y anular el otro (o, si la vigencia ya inició, gestionar con Conecta Tránsito).
3. **Datos personales en logs**: purgar los logs del 27/11 20:00 al 30/11 10:20, evaluar el reporte a la SIC y notificar al oficial de protección de datos.
4. Acordar con Leasing Cordillera la reanudación a ritmo controlado (o un endpoint de cotización por lote) y **no repetir** automáticamente las cotizaciones con advertencia.
5. **Postmortem sin culpables** y revisión de cambios: toda nueva dependencia de un sistema con cuota requiere un presupuesto de llamadas.
