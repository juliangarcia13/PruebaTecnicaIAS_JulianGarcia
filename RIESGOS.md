# RIESGOS — Riesgos técnicos de la solución

Escala: **Probabilidad** Baja / Media / Alta · **Impacto** Bajo / Medio / Alto / Crítico.
Prioridad = combinación de ambas. "Estado" indica si la mitigación ya está en el código o queda propuesta.

| ID | Riesgo | Prob. | Impacto | Mitigación | Estado |
|---|---|---|---|---|---|
| R-01 | **RVP no disponible por horas**: los SOAT quedan `PENDIENTE` y, si pasan 24 h, en `REVISION_MANUAL`; el vehículo no aparece ante las autoridades | Media | Crítico | Reintentos con backoff hasta el plazo; `WARN rvp.registro.revision_manual` para alertar. **Propuesto:** alerta por antigüedad de la cola (p. ej. PENDIENTE > 2 h), tablero de backlog y procedimiento manual con Conecta Tránsito | Parcial |
| R-02 | **Cola de registro mayor que la cuota**: con 3/s caben ≈ 259.000 registros/día. Expedir las 41.000 placas de la flota en un bloque deja ≈ 3,8 h de cola | Media | Alto | Limitador global; prioridad por antigüedad (`ORDER BY registro_proximo_intento`). **Propuesto:** acordar con el portal empresarial un ritmo de expedición, métrica de tamaño y edad de la cola, y negociar una cuota mayor con Conecta Tránsito | Parcial |
| R-03 | **SOAT de otra aseguradora** (caso HQN215): solo se detecta al registrar, **después de cobrar**; queda en `REVISION_MANUAL` | Media | Alto | Decisión consciente (D-07): consultar el RVP antes de expedir causó el incidente. **Propuesto:** consulta previa solo en la **expedición** (no en la cotización) y con su propio presupuesto de cuota, o cruce nocturno por lotes para las flotas | Aceptado |
| R-04 | **Diferencias entre el simulador y el RVP real** (nombres de campos de error como `codigo`, `Retry-After`, ventana del límite) | Media | Alto | La prueba de contrato fija lo que enviamos y cómo leemos cada respuesta documentada. **Propuesto:** validar contra el sandbox de Conecta Tránsito y pasar a un contrato compartido (Pact/OpenAPI) | Parcial |
| R-05 | **Fuga de datos personales** por un log nuevo (p. ej. alguien registra el DTO o la excepción) | Media | Alto | `toString()` enmascarado en los DTO, errores sin eco de valores, prueba que busca la PII en la salida de logs, cifrado AES-256-GCM de documento y celular. **Propuesto:** filtro de enmascaramiento en logback y escaneo de logs en CI | Parcial |
| R-06 | **Gestión de claves**: la clave AES y la HMAC están en variables de entorno; perder la clave hace ilegibles los documentos, y una filtración los expone | Baja | Crítico | Prefijo de versión `v1.` para rotar. **Propuesto:** KMS/Vault, rotación periódica y re-cifrado en segundo plano | Parcial |
| R-07 | **Reloj de negocio fijado en producción** (`SOAT_RELOJ_FIJO`) por error: fechas de expedición y vigencias equivocadas | Baja | Alto | Vacío por defecto. **Propuesto:** prohibirlo con el perfil `prod` y un `WARN` al arrancar | Pendiente |
| R-08 | **Contención en filas calientes**: `consecutivo_soat` (una fila por año) y `rvp_limite` (una sola fila) serializan las transacciones | Baja | Medio | Transacciones cortas (≈ 20 ms medido); 2 exp/s de pico está muy lejos del límite. **Propuesto:** si crece 50×, pasar el consecutivo a bloques preasignados por instancia | Aceptado |
| R-09 | **Bloqueo sin tiempo máximo**: un `FOR UPDATE` sobre el vehículo o la espera de una Idempotency-Key en uso pueden colgarse si otra transacción queda bloqueada | Baja | Medio | Transacciones cortas, sin llamadas externas adentro. **Propuesto:** `lock_timeout`/`statement_timeout` de 2–3 s y respuesta 503 con `Retry-After` | Pendiente |
| R-10 | **Crecimiento de la tabla `idempotencia`** (≈ 1.900 filas/día + picos) | Alta | Bajo | **Propuesto:** purga de claves de más de 7 días (job o partición por fecha) | Pendiente |
| R-11 | **Caché de tarifas desactualizada** hasta 5 min tras cambiar una tarifa: cotización y expedición podrían diferir | Baja | Medio | Las tarifas se publican con semanas de anticipación (2027 el 06/11/2026). **Propuesto:** invalidación por evento | Aceptado |
| R-12 | **Arriendo (30 s) menor que un intento real** (pausa larga de GC o red): otra instancia reintenta el mismo SOAT | Baja | Bajo | El reintento usa el mismo `numeroPoliza`: el RVP responde 409 y queda REGISTRADO; las actualizaciones exigen `estado_registro='PENDIENTE'` | Mitigado |
| R-13 | **El balanceador (nginx) guarda en caché las IP** de las instancias: al recrear un contenedor responde 502 hasta reiniciarlo (observado en las pruebas) | Media | Medio | **Propuesto:** `resolver` con TTL o el balanceador administrado de la plataforma | Pendiente |
| R-14 | **Prueba de carga poco representativa**: 7 placas, BD casi vacía, todo en una máquina; la mayoría de expediciones son rechazos | Alta | Medio | Los índices cubren las consultas de 14,6 M filas (`ix_soat_placa_fin_vigencia`, PK de vehiculo). **Propuesto:** repetir con un volumen sintético de millones de filas y placas distintas en un entorno similar a producción | Pendiente |
| R-15 | **Nombre y correo del tomador en texto plano** en la BD (la norma exige cifrar documento y celular) | Media | Medio | Nunca se registran en logs ni se envían al RVP; `GET /soat/{numero}` no los devuelve. **Propuesto:** cifrarlos también o restringir columnas por rol | Aceptado |
| R-16 | **Tokens de canal estáticos** en variable de entorno; rotarlos exige reiniciar | Media | Medio | Hash SHA-256 en memoria y comparación en tiempo constante. **Propuesto:** OAuth2 client credentials o un gestor de secretos con recarga | Pendiente |
| R-17 | **Cambio de año**: el consecutivo y la tarifa dependen del año (expedición e inicio) | Baja | Medio | Fila de consecutivo por año, creada con `ON CONFLICT`; pruebas de cruce 2026 → 2027 (JRT482) | Mitigado |
| R-18 | **Anulación de SOAT aún no implementada**: hoy un SOAT expedido por error no se puede anular | Alta | Medio | Guía en GUIA-EXTENSION.md | Pendiente |

## Riesgos que la solución elimina (frente a soat-legacy)

| Riesgo de soat-legacy | Cómo se elimina |
|---|---|
| Cotización acoplada a la cuota del RVP | La cotización no llama al RVP |
| Escalar instancias aumenta las llamadas al RVP | Limitador global en la BD |
| Doble expedición por reenvío entre instancias | Idempotencia en BD en la misma transacción |
| SOAT expedido y nunca registrado | Outbox durable con reintentos hasta el plazo |
| Datos personales en logs | Sin log del cuerpo y con prueba automática que lo verifica |
