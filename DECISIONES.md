# Registro de decisiones — DS-BE-20261119-d2gb
Inicio: 10:21 · Fin de la Parte 1: 11:32 · Fin: 11:57

## Supuestos

| # | Supuesto | Por qué lo asumí | Qué cambiaría si es falso |
|---|---|---|---|
| S-01 | La fecha de expedición es la fecha local de Colombia (`America/Bogota`) del momento en que el servicio recibe la solicitud | Glosario 4.3; el servidor puede estar en UTC (a las 19:00–23:59 de Colombia ya es el día siguiente en UTC) | Nada en el diseño: `Clock` inyectado con zona configurable |
| S-02 | La cotización aplica **únicamente** las reglas de 4.3 (datos locales); no informa si hay SOAT de otra aseguradora | 4.3 no incluye ese caso como rechazo, y consultarlo en línea causó el incidente | Habría que cruzar contra el RVP por lotes o en la expedición (ver D-07) |
| S-03 | `422 SUPERPOSICION_VIGENCIA` al registrar → `REVISION_MANUAL` | 4.3 solo define REVISION_MANUAL para DATOS_INVALIDOS y plazo vencido, pero este caso (HQN215) tampoco se resuelve reintentando: requiere una persona que lo pueda validar manualmente | Nuevo estado o anulación automática + reembolso |
| S-04 | Si ninguna tarifa aplica, se rechaza con el nuevo motivo `TARIFA_NO_ENCONTRADA`. Pasa en dos casos: el vehículo no cuenta con cilindraje (EVL118, eléctrico) o la fecha de inicio cae en un año sin tarifa publicada (p. ej. 2028) | Cobrar una prima inventada (ej.: cilindraje = 0) es peor que rechazar con motivo claro; el valor del SOAT lo fija la regulación | Agregar filas de tarifa para eléctricos o una regla de equivalencia. |
| S-05 | Inicio el 29 de febrero → fin el 28 de febrero del año siguiente | "Inicio + 1 año − 1 día": el aniversario del 29/02 en año no bisiesto se toma como 01/03 | Cambiar `ReglasSoat.finVigencia` (tiene prueba) |
| S-06 | Orden de validación: MATRICULA_CANCELADA → SOAT_VIGENTE → FECHA_INICIO_INVALIDA → TARIFA_NO_ENCONTRADA | Del motivo más definitivo al más corregible por el canal | Reordenar en `ReglasSoat` |
| S-07 | Un SOAT cuyo `fin_vigencia` es hoy sigue vigente: el nuevo empieza mañana | Glosario: vigente si `fin_vigencia >= fecha de expedición` | — |
| S-08 | La repetición con la misma Idempotency-Key responde **201 con el SOAT actual** (el `estadoRegistro` puede haber avanzado de PENDIENTE a REGISTRADO) | El canal solo necesita el resultado; devolver el estado más reciente es más útil que una copia congelada | Guardar la respuesta serializada en la tabla `idempotencia` |
| S-09 | Misma clave con **otro cuerpo** → 422 `IDEMPOTENCY_KEY_REUTILIZADA` | Es un error del canal; devolver el resultado anterior ocultaría el error | — |
| S-10 | La clave es única **por canal** (PK `canal, clave`) | Los UUID son de cada canal; evita que un canal afecte a otro | — |
| S-11 | 400/401/404 no consumen la clave; un RECHAZADO sí (es un 201 con fila guardada) | El enunciado pide guardar las rechazadas | — |
| S-12 | `GET /soat/{numero}` devuelve tipo y **documento enmascarado** del tomador; no devuelve nombre, celular ni correo | "Campos del SOAT" no exige los datos personales; minimización (Ley 1581) | Agregarlos tras autorización por canal |
| S-13 | El RVP responde errores como `{"codigo": "...", ...}` y el 409 incluye `registroId` | 4.2 lista códigos y campos, pero no el formato exacto | Ajustar `ClienteRvp.clasificarRegistro` y la prueba de contrato |
| S-14 | El plazo de 24 h se cuenta desde `creado_en` (instante de la expedición) | 4.2: "dentro de las 24 horas siguientes a su expedición" | Cambiar `PoliticaRegistro` |
| S-15 | El consecutivo de 2026 continúa desde el mayor número semilla (214876) | En producción se migraría desde el máximo de soat-legacy | Ajuste en la carga inicial |
| S-16 | Los SOAT semilla están REGISTRADO, con `registroId` nulo | La tabla semilla no trae ese dato | — |
| S-17 | Placa: 5–6 caracteres alfanuméricos, normalizada a mayúsculas; correo en minúsculas | Placas colombianas (ABC123 / ABC12D) | Ajustar la validación |
| S-18 | En la tabla tarifa no hay rangos solapados para la misma combinación | Son datos regulatorios validados | Validar en la migración y fallar si hay ambigüedad |
| S-19 | Los canales no necesitan el número antes de que el RVP confirme: se entrega con `estadoRegistro=PENDIENTE` | El plazo legal es 24 h y el canal cobra con EXPEDIDO; esperar al RVP en la solicitud rompe el p95 de 800 ms y el corte de 4 s | — |

## Decisiones

### D-01 Se optó por utilizar las siguientes tecnologías: Java 21 + Spring Boot 3.3
- **Tema:** stack
- **Contexto:** lenguaje libre; tengo que defenderlo sin IA; Windows con JDK 21 y Docker.
- **Alternativas consideradas:** Node/NestJS (rápido de escribir, pero `pg`/ORM menos explícitos en transacciones y bloqueos); .NET 8 (muy capaz, menos dominio propio); Quarkus (arranque rápido, menos familiar).
- **Decisión:** Java 21 + Spring Boot 3.3.5 + Maven Wrapper.
- **Por qué:** es el stack que mejor domino; transacciones declarativas, `@Scheduled`, validación y `JdbcClient` sin librerías extra; *records* y *sealed* + `switch` hacen explícitos los resultados del RVP.
- **Consecuencias y trade-offs:** imagen y arranque más pesados (≈ 300 MB por instancia); el wrapper evita depender de Maven instalado.
- **Dónde se ve:** `pom.xml`, `mvnw`.

### D-02 PostgreSQL
- **Tema:** datos
- **Contexto:** BD relacional obligatoria; colas, idempotencia y limitador compartidos por 3 instancias.
- **Alternativas consideradas:** MySQL 8 (instalado en la máquina; tiene SKIP LOCKED pero no índices parciales ni FK diferibles); H2 (solo pruebas, SQL distinto).
- **Decisión:** PostgreSQL 16.
- **Por qué:** `FOR UPDATE SKIP LOCKED` para la cola, **índices parciales** (`WHERE estado='EXPEDIDO'`, `WHERE estado_registro='PENDIENTE'`) que mantienen pequeños los índices calientes con 14,6 M filas, `INSERT … ON CONFLICT … RETURNING` y FK `DEFERRABLE`.
- **Consecuencias y trade-offs:** SQL con dialecto de PostgreSQL (portar requiere ajustes).
- **Dónde se ve:** `V1__esquema.sql`, `docker-compose.yml`.

### D-03 JDBC explícito (`JdbcClient`) en lugar de JPA
- **Tema:** patrón
- **Contexto:** las operaciones críticas son SQL específico: bloqueos, SKIP LOCKED, ON CONFLICT, actualizaciones condicionales.
- **Alternativas consideradas:** Spring Data JPA/Hibernate (menos código CRUD, pero esconde el SQL y complica estos patrones); jOOQ (tipado, otra dependencia).
- **Decisión:** `JdbcClient` con SQL escrito a mano y `RowMapper`.
- **Por qué:** se lee exactamente qué consulta va a la BD (el incidente mostró `SELECT *`); sin N+1 ni *flush* implícito.
- **Consecuencias y trade-offs:** más código de mapeo; los cambios de columnas se hacen a mano en `COLUMNAS`/`MAPPER`.
- **Dónde se ve:** `persistencia/*Repositorio.java`.

### D-04 Migraciones con Flyway; semilla de vehículos y SOAT desde Java
- **Tema:** datos
- **Contexto:** esquema versionado; los documentos semilla deben quedar cifrados con la clave del entorno.
- **Alternativas consideradas:** `schema.sql` de Spring (sin versionado); Liquibase (más verboso); semilla en SQL (dejaría documentos en claro en el repositorio y en la BD).
- **Decisión:** Flyway para esquema y tarifas (datos públicos); `CargadorSemilla` (idempotente, `ON CONFLICT DO NOTHING`) para vehículos y SOAT.
- **Por qué:** el cifrado necesita la clave de la aplicación; con 3 instancias arrancando a la vez, la semilla tiene que ser idempotente.
- **Consecuencias y trade-offs:** la semilla se desactiva en producción con `SOAT_SEMILLA=false`.
- **Dónde se ve:** `db/migration/`, `semilla/CargadorSemilla.java`.

### D-05 Reglas de negocio como función pura compartida
- **Tema:** diseño
- **Contexto:** la cotización y la expedición deben dar exactamente el mismo resultado; las pruebas necesitan la fecha controlada.
- **Alternativas consideradas:** reglas dentro del servicio con acceso a BD (difíciles de probar); motor de reglas (excesivo para 8 reglas).
- **Decisión:** `ReglasSoat.liquidar(vehiculo, finVigenciaActual, tarifas, fechaExpedicion, fechaInicio)` sin Spring, BD ni reloj.
- **Por qué:** una sola implementación para ambos endpoints; 23 pruebas unitarias en milisegundos con los datos semilla.
- **Consecuencias y trade-offs:** el servicio prepara los datos (vehículo, fin de vigencia, tarifas) antes de llamarla.
- **Dónde se ve:** `dominio/ReglasSoat.java`, `ReglasSoatTest`.

### D-06 La cotización no llama al RVP
- **Tema:** arquitectura · rendimiento
- **Contexto:** 600 cotizaciones/min con p95 ≤ 300 ms frente a un RVP de 4/s y p99 de 8 s. Causa raíz del incidente.
- **Alternativas consideradas:** consulta en línea (como 3.5.0: imposible, 10/s > 4/s); consulta con caché por placa (41.000 placas distintas: la caché casi no ayuda y sigue consumiendo cuota); consulta asíncrona con resultado posterior (complica el contrato del endpoint).
- **Decisión:** solo datos locales: tarifas en memoria + una consulta indexada por placa.
- **Por qué:** cumple el p95 con margen (9,5 ms medido) y aísla el endpoint de mayor volumen de la cuota externa.
- **Consecuencias y trade-offs:** la cotización no avisa de un SOAT de otra aseguradora (ver D-07, R-03).
- **Dónde se ve:** `SoatServicio.cotizar`.

### D-07 SOAT de otra aseguradora: sin consulta previa, resolución en el registro
- **Tema:** diseño
- **Contexto:** HQN215 tiene SOAT de PAC02 vigente; 4.3 no lo define como rechazo.
- **Alternativas consideradas:** consultar el RVP en la cotización (causó el incidente); consultarlo en la expedición (1 llamada más por expedición: con 2 exp/s de pico + 2 registros/s se llega al 4/s, sin margen para los reintentos); cruce nocturno por lotes (útil para flotas, fuera de alcance).
- **Decisión:** se expide según 4.3; si el RVP responde `422 SUPERPOSICION_VIGENCIA`, el SOAT pasa a `REVISION_MANUAL` con el detalle (número y aseguradora existentes) y un log `WARN`.
- **Por qué:** la cuota del RVP se reserva para lo obligatorio (registrar dentro de 24 h).
- **Consecuencias y trade-offs:** un tomador puede pagar un SOAT que no se puede registrar: requiere gestión manual (R-03).
- **Dónde se ve:** `PoliticaRegistro`, `RegistroRvpIntegracionTest.superposicion_...`.

### D-08 Registro asíncrono con *outbox* sobre la tabla `soat`
- **Tema:** arquitectura
- **Contexto:** POST /soat debe tener p95 ≤ 800 ms y los canales cortan a los 4 s; el RVP tiene p99 de 8 s, cuota de 4/s y respuestas inciertas.
- **Alternativas consideradas:** registro síncrono (legacy: incumple latencia y pierde registros ante 429); *broker* (Kafka/RabbitMQ: infraestructura extra y escritura dual BD + broker sin transacción común); tabla outbox separada (más flexible para varios tipos de evento, una tabla más).
- **Decisión:** el SOAT se inserta con `estado_registro=PENDIENTE` y `registro_proximo_intento=now()` en la misma transacción; esa fila **es** la entrada de la cola (índice parcial).
- **Por qué:** atómico (no hay SOAT expedido sin entrada en la cola), durable ante reinicios y sin infraestructura nueva.
- **Consecuencias y trade-offs:** el canal recibe `PENDIENTE` y debe consultar `GET /soat/{numero}` para ver `REGISTRADO`; la cola vive en la BD transaccional (bien para ≈ 2/s).
- **Dónde se ve:** `SoatServicio.expedir`, `SoatRepositorio.reclamarPendientes`, `RegistradorRvp`.

### D-09 Limitador global en PostgreSQL con espaciado mínimo (3/s)
- **Tema:** rendimiento · operación
- **Contexto:** 4/s **para toda Vialtra**, sumando operaciones; 3 instancias (6 en el incidente).
- **Alternativas consideradas:** Redis *token bucket* (preciso, pero componente nuevo); 4/3 por instancia en memoria (se rompe al escalar o si una instancia cae); contador por ventana fija de 1 s (permite ráfagas de hasta 2× en el borde de la ventana); un único worker líder (sin limitador, pero hay que elegir líder).
- **Decisión:** una fila `rvp_limite` y `UPDATE … WHERE ultimo_permiso <= clock_timestamp() - 1/límite`: 1 permiso cada 333 ms con el reloj de la BD. Límite configurable (3 por defecto). Si no hay permiso, no se llama.
- **Por qué:** 333 ms de espaciado ⇒ como máximo 4 llamadas en **cualquier** ventana deslizante de 1 s, sin importar cómo mida el RVP; un único reloj para todas las instancias; sin infraestructura nueva.
- **Consecuencias y trade-offs:** una consulta a la BD por permiso (≈ 1 ms, ≤ 3/s); capacidad de ≈ 259.000 llamadas/día, que se reservan para el registro.
- **Dónde se ve:** `LimitadorRvpPostgres`, `rvp_limite` en `V1__esquema.sql`.

### D-10 Worker en todas las instancias con `FOR UPDATE SKIP LOCKED` y arriendo
- **Tema:** patrón · operación
- **Contexto:** 3 instancias sin afinidad que pueden reiniciarse en cualquier momento.
- **Alternativas consideradas:** elección de líder / ShedLock (un solo worker; si el líder cae hay espera); servicio worker separado (otro despliegue).
- **Decisión:** cada instancia reclama lotes de 3 con un `UPDATE … WHERE id IN (SELECT … FOR UPDATE SKIP LOCKED) RETURNING` que corre `registro_proximo_intento` 30 s (arriendo).
- **Por qué:** sin coordinación extra; si una instancia muere a mitad del intento, el arriendo vence y otra lo retoma; el limitador controla el ritmo total.
- **Consecuencias y trade-offs:** puede haber un intento duplicado en casos extremos (el RVP responde 409, ver D-12, R-12).
- **Dónde se ve:** `SoatRepositorio.reclamarPendientes`, `RegistradorRvp`.

### D-11 Reintentos con backoff exponencial y jitter, hasta el plazo de 24 h
- **Tema:** patrón
- **Contexto:** legacy reintentaba de inmediato 3 veces (amplificaba el exceso) y luego marcaba `ERROR` final.
- **Alternativas consideradas:** Resilience4j `Retry` en memoria (no sobrevive a reinicios y bloquea un hilo); intervalo fijo (sincroniza las reanudaciones).
- **Decisión:** `PoliticaRegistro` (pura): 2 s × 2ⁿ con tope de 5 min y jitter ±20 %. 429 espera `Retry-After` y **no cuenta como intento**. Sin cupo local, reintento en ≈ 400 ms. Al vencer 24 h → `REVISION_MANUAL`.
- **Por qué:** la programación del reintento se guarda en la BD (durable) y es determinista en pruebas.
- **Consecuencias y trade-offs:** con el tope de 5 min se hacen ≈ 290 intentos en 24 h en el peor caso, dentro de la cuota.
- **Dónde se ve:** `rvp/PoliticaRegistro.java`, `PoliticaRegistroTest`.

### D-12 `409 POLIZA_DUPLICADA` = registrado; sin consulta previa al reintentar
- **Tema:** diseño
- **Contexto:** "un 503 o un corte por tiempo pueden ocurrir después de que el registro quedó hecho" (caso VS26000431187).
- **Alternativas consideradas:** `GET ?numeroPoliza` antes de cada reintento (una llamada más de la cuota en cada reintento); marcar error (legacy).
- **Decisión:** reintentar el POST con el **mismo** `numeroPoliza`; un 409 se toma como REGISTRADO con el `registroId` que trae.
- **Por qué:** el número lo asigna Vialtra y no cambia, así que el registro es idempotente del lado del RVP: 1 llamada en lugar de 2.
- **Consecuencias y trade-offs:** depende de que el 409 traiga el `registroId` (el contrato lo dice).
- **Dónde se ve:** `ClienteRvp`, `RegistroRvpIntegracionTest.tras_503_que_si_registro...`.

### D-13 Token del RVP reutilizado por instancia
- **Tema:** rendimiento
- **Contexto:** legacy pedía un token por llamada (duplicaba el consumo de cuota).
- **Alternativas consideradas:** token compartido en la BD (1 token para las 3 instancias, pero hay que guardar un secreto en la BD); por llamada (legacy).
- **Decisión:** caché en memoria por instancia; se renueva 60 s antes de vencer (900 s) o ante un 401; la renovación también pasa por el limitador.
- **Por qué:** 3 instancias × 1 token cada 14 min ≈ 0,004 llamadas/s: despreciable, y simple.
- **Consecuencias y trade-offs:** hasta 3 tokens vigentes a la vez.
- **Dónde se ve:** `ClienteRvp.renovarToken`.

### D-14 Idempotencia en la BD, en la misma transacción que el SOAT
- **Tema:** patrón
- **Contexto:** el canal reenvía con la misma clave tras 4 s y el balanceador puede mandarla a otra instancia (caso MTU84E).
- **Alternativas consideradas:** memoria local (legacy: falla con 3 instancias); Redis (componente nuevo, sin atomicidad con la BD); registro "EN_PROCESO" + 409 al reenvío (obliga al canal a reintentar de nuevo).
- **Decisión:** `INSERT … ON CONFLICT DO NOTHING` sobre PK `(canal, clave)` al inicio de la transacción. Un reenvío concurrente **espera** el bloqueo de la fila única y luego lee el resultado. FK al SOAT diferida al commit.
- **Por qué:** atómico: o quedan la clave y el SOAT, o ninguno; funciona entre instancias y tras reinicios.
- **Consecuencias y trade-offs:** la tabla crece (purga pendiente, R-10).
- **Dónde se ve:** `IdempotenciaRepositorio`, prueba `reenvios_concurrentes_...`.

### D-15 Huella de la solicitud con HMAC-SHA256
- **Tema:** seguridad
- **Contexto:** para detectar "misma clave, otro cuerpo" se guarda una huella del cuerpo, que contiene datos personales.
- **Alternativas consideradas:** SHA-256 simple (las cédulas son un espacio pequeño: se revierte por fuerza bruta); guardar el cuerpo (expone datos).
- **Decisión:** HMAC-SHA256 con clave del entorno (`SOAT_CLAVE_HMAC`).
- **Por qué:** sin la clave no es reversible.
- **Consecuencias y trade-offs:** rotar la clave invalida la comparación de claves antiguas (son de vida corta).
- **Dónde se ve:** `CifradorDatos.hmac`.

### D-16 Bloqueo pesimista de la placa durante la expedición
- **Tema:** datos
- **Contexto:** dos solicitudes simultáneas de la misma placa con distinta clave (p. ej. dos canales) podrían expedir dos SOAT.
- **Alternativas consideradas:** índice único parcial (no expresa "vigencias que se cruzan"); aislamiento SERIALIZABLE (reintentos por fallo de serialización); bloqueo optimista con versión (necesita reintento).
- **Decisión:** `SELECT … FROM vehiculo WHERE placa=? FOR UPDATE` dentro de la transacción.
- **Por qué:** serializa solo la misma placa; la segunda solicitud ve el SOAT de la primera y recibe SOAT_VIGENTE.
- **Consecuencias y trade-offs:** bloqueo corto (≈ 20 ms); falta `lock_timeout` (R-09).
- **Dónde se ve:** `VehiculoRepositorio.bloquear`, prueba `solicitudes_concurrentes_de_la_misma_placa...`.

### D-17 Consecutivo en tabla contador por año
- **Tema:** datos
- **Contexto:** "9 dígitos consecutivos" por año de expedición, únicos entre 3 instancias.
- **Alternativas consideradas:** `SEQUENCE` de PostgreSQL (más rápida, pero deja huecos en rollback y no se reinicia por año); contador en memoria (duplicados entre instancias); bloques por instancia (huecos y desorden).
- **Decisión:** `INSERT … ON CONFLICT (anio) DO UPDATE SET ultimo = ultimo + 1 RETURNING`, dentro de la transacción y solo si se expide.
- **Por qué:** sin huecos (el número es un certificado) y la fila del año nuevo se crea sola.
- **Consecuencias y trade-offs:** serializa las expediciones mientras dura el commit; suficiente para ≈ 2/s (R-08).
- **Dónde se ve:** `ConsecutivoRepositorio`.

### D-18 Cifrado en la aplicación con AES-256-GCM (documento y celular)
- **Tema:** seguridad
- **Contexto:** Ley 1581: documento y celular cifrados; secretos en variables de entorno.
- **Alternativas consideradas:** `pgcrypto` (la clave viaja en el SQL y puede quedar en logs de la BD); cifrado de disco/TDE (no protege ante quien tiene acceso SQL o a un respaldo lógico); bóveda de tokenización (lo ideal, pero es infraestructura).
- **Decisión:** AES-256-GCM en Java, IV aleatorio por valor, formato versionado `v1.<base64>`.
- **Por qué:** la BD y sus respaldos nunca ven el texto plano; GCM autentica (detecta manipulación); la versión permite rotar.
- **Consecuencias y trade-offs:** no se puede buscar por documento (haría falta un índice ciego HMAC); la gestión de la clave queda fuera (R-06).
- **Dónde se ve:** `CifradorDatos`, prueba `documento_y_celular_se_guardan_cifrados...`.

### D-19 Autenticación con token de servicio por canal, filtro propio
- **Tema:** seguridad
- **Contexto:** "token de servicio del canal en Authorization"; no se piden proveedores reales.
- **Alternativas consideradas:** Spring Security (más configuración para un único esquema bearer estático); OAuth2/JWT (fuera de alcance); mTLS (infraestructura).
- **Decisión:** `OncePerRequestFilter` que compara el SHA-256 del token con `MessageDigest.isEqual` (tiempo constante) contra los tokens de `SOAT_TOKENS_CANAL`; el canal queda como atributo de la solicitud.
- **Por qué:** suficiente y fácil de auditar; el canal identificado permite separar las claves de idempotencia y auditar.
- **Consecuencias y trade-offs:** rotar tokens exige reiniciar (R-16).
- **Dónde se ve:** `FiltroAutenticacionCanal`.

### D-20 Datos sensibles fuera de logs y de respuestas de error
- **Tema:** seguridad
- **Contexto:** legacy registró cuerpos con documento, celular y correo.
- **Alternativas consideradas:** filtro de enmascaramiento por regex en logback (atrapa algunos patrones, no todos); confiar en la disciplina (falló).
- **Decisión:** nunca se registra el cuerpo; `toString()` enmascarado en DTO y comandos; los 400 informan solo el **nombre** del campo; el manejador genérico registra solo el tipo de excepción; prueba automática que busca la PII en la salida.
- **Por qué:** defensa en capas más una prueba que falla si alguien agrega un log con datos personales.
- **Consecuencias y trade-offs:** depurar problemas de un tomador exige consultar la BD con permisos.
- **Dónde se ve:** `Dtos`, `ManejadorErrores`, `SolicitudExpedicion.toString`.

### D-21 Solo los campos del contrato hacia el RVP
- **Tema:** seguridad · diseño
- **Contexto:** "al RVP solo se envían los campos de su contrato".
- **Alternativas consideradas:** reutilizar la entidad `SoatRegistro` o un `Map` (cualquier campo nuevo de la entidad se enviaría sin que nadie lo note); serializar la entidad con `@JsonIgnore`/`@JsonView` (lista negra: un campo nuevo se filtra por defecto); MapStruct (dependencia extra y de todas formas hay que definir el tipo destino).
- **Decisión:** record `SolicitudRegistroRvp` con exactamente los 9 campos y formato de fecha fijado con `@JsonFormat`.
- **Por qué:** es una lista blanca: el tipo hace imposible enviar nombre, celular o correo, y la prueba de contrato verifica el conjunto exacto de campos. (La prueba encontró que, sin `@JsonFormat`, las fechas podían salir como arreglo según la configuración de Jackson.)
- **Consecuencias y trade-offs:** un mapeo más que mantener a mano en `RegistradorRvp.procesar`; si el contrato del RVP cambia, hay que actualizar el record y la prueba de contrato (es lo deseado: el cambio queda explícito).
- **Dónde se ve:** `SolicitudRegistroRvp`, `ContratoRvpTest.solicitud_de_registro_cumple_el_contrato`.

### D-22 Tarifas en caché en memoria
- **Tema:** rendimiento
- **Contexto:** 10 filas que cambian una vez al año; 600 cotizaciones/min.
- **Alternativas consideradas:** consultar en cada solicitud (legacy: barata, pero innecesaria); Caffeine/Redis (dependencia para 10 filas).
- **Decisión:** lista inmutable `volatile` cargada al arrancar y refrescada cada 5 min.
- **Por qué:** elimina una consulta por cotización y por expedición.
- **Consecuencias y trade-offs:** hasta 5 min de desfase tras cambiar una tarifa (R-11).
- **Dónde se ve:** `tarifa/CacheTarifas.java`.

### D-23 Montos en `long` con aritmética entera
- **Tema:** diseño
- **Contexto:** pesos enteros; redondeo de la contribución al peso y del total a la centena, la mitad hacia arriba.
- **Alternativas consideradas:** `double` (errores de representación); `BigDecimal` (correcto, pero más verboso para enteros).
- **Decisión:** `contribucion = (prima + 1) / 2`; `total = ((suma + 50) / 100) * 100`.
- **Por qué:** exacto y fácil de razonar; pruebas con 825.950 → 826.000 y 825.949 → 825.900.
- **Consecuencias y trade-offs:** las fórmulas solo valen para montos positivos y para el 50 % exacto; si la regulación cambia el porcentaje o introduce decimales, hay que pasar a `BigDecimal` con `RoundingMode.HALF_UP`.
- **Dónde se ve:** `dominio/Montos.java`.

### D-24 Reloj inyectable y fecha controlada
- **Tema:** pruebas
- **Contexto:** las reglas dependen de "hoy en Colombia"; las pruebas deben ser deterministas.
- **Alternativas consideradas:** `LocalDate.now()` directo (no se puede probar); fecha en un encabezado (abre una puerta para manipular la fecha).
- **Decisión:** bean `Clock` (America/Bogota) y propiedad `soat.reloj-fijo` para pruebas y demos; el worker usa su propio reloj UTC real para plazos y reintentos.
- **Por qué:** `Clock` es la forma estándar de Java para controlar el tiempo: las reglas reciben la fecha y las pruebas fijan 2026-11-30 sin trucos; la fecha nunca viene del cliente.
- **Consecuencias y trade-offs:** riesgo de dejarlo fijo en producción (R-07).
- **Dónde se ve:** `RelojConfig`, `application-test.yml`.

### D-25 Simulador del RVP como proceso aparte en el mismo jar
- **Tema:** arquitectura · pruebas
- **Contexto:** simular latencia, errores, límite y pólizas de otras aseguradoras de forma configurable.
- **Alternativas consideradas:** WireMock standalone con *mappings* (difícil modelar estado, superposición y límite); módulo Maven aparte (más estructura); dentro del servicio con un perfil (compartiría proceso y recursos con lo que se prueba).
- **Decisión:** `co.vialtra.rvpsim` con su propio `main` y `rvpsim.yml`, lanzado con `-Dloader.main` (layout ZIP); configurable en caliente con `PUT /sim/configuracion`. Incluye 503 **después** de registrar.
- **Por qué:** necesita estado (pólizas registradas, superposición, ventana del límite) que los *mappings* estáticos no modelan bien; como proceso aparte se comporta como un sistema externo real (red, latencia, reinicios) y no se instala nada más.
- **Consecuencias y trade-offs:** estado en memoria (se pierde al reiniciar, como se vio en las pruebas manuales); no reemplaza al sandbox real (R-04).
- **Dónde se ve:** `src/main/java/co/vialtra/rvpsim`, `docker-compose.yml`.

### D-26 Prueba de contrato del lado consumidor con WireMock
- **Tema:** pruebas
- **Contexto:** "verifica tus llamadas contra el contrato del RVP".
- **Alternativas consideradas:** Pact (lo ideal con un proveedor real que verifique; aquí no hay); JSON Schema (otra dependencia, cubre solo el cuerpo); Spring Cloud Contract (pensado para cuando uno es el proveedor).
- **Decisión:** WireMock graba lo que `ClienteRvp` envía y se comprueban rutas, encabezados, **conjunto exacto de campos**, formatos (13 caracteres, `^VS\d{11}$`, fechas ISO, prima entera) y la clasificación de cada respuesta documentada.
- **Por qué:** prueba el código real (incluida la serialización) sin red.
- **Consecuencias y trade-offs:** solo verifica el lado consumidor: si el RVP real difiere de lo documentado (p. ej. el campo `codigo` de los errores, supuesto S-13), la prueba no lo detecta (R-04).
- **Dónde se ve:** `ContratoRvpTest`.

### D-27 Pruebas de integración con PostgreSQL embebido (zonky)
- **Tema:** pruebas
- **Contexto:** "un solo comando"; Docker Desktop 29 exige API ≥ 1.44, que versiones conocidas de Testcontainers no soportan.
- **Alternativas consideradas:** Testcontainers (lo habitual; riesgo de incompatibilidad con Docker 29); H2 en modo PostgreSQL (no soporta SKIP LOCKED/ON CONFLICT igual: probaría otra cosa); exigir `docker compose up` antes (rompe el "un solo comando").
- **Decisión:** `io.zonky.test:embedded-postgres`: PostgreSQL real como binario, sin Docker.
- **Por qué:** las pruebas ejercitan el mismo SQL de producción (SKIP LOCKED, ON CONFLICT, índices parciales, FK diferida) y corren con `./mvnw test` en cualquier máquina con JDK 21, tenga o no Docker.
- **Consecuencias y trade-offs:** descarga ≈ 30 MB la primera vez; la versión de PostgreSQL embebida puede no coincidir exactamente con la de producción.
- **Dónde se ve:** `BaseIntegracion`.

### D-28 Prueba de carga con k6, pico combinado y umbrales
- **Tema:** pruebas · rendimiento
- **Contexto:** medir el endpoint más exigido (cotización, 600/min, p95 300 ms).
- **Alternativas consideradas:** JMeter/Gatling (más pesados); medir solo la cotización (menos realista).
- **Decisión:** k6 en Docker con dos escenarios a tasa constante (600 cot/min con hasta 30 VU, como el portal; 120 exp/min) y umbrales p95 que hacen fallar la ejecución.
- **Por qué:** la tasa constante (no por usuarios) reproduce los 600/min del portal aunque el servicio se ponga lento, y medir ambos endpoints a la vez muestra si la expedición afecta a la cotización; corre en Docker, sin instalar nada.
- **Consecuencias y trade-offs:** la medición es local y con pocos datos (R-14).
- **Dónde se ve:** `carga/pico.js`, resultados en README.

### D-29 Balanceador nginx sin afinidad y sin reintentar POST
- **Tema:** operación
- **Contexto:** 3 instancias sin afinidad.
- **Alternativas consideradas:** afinidad por IP (tapa los problemas de idempotencia en lugar de resolverlos, y el enunciado dice que no hay afinidad); Traefik (descubre contenedores solo, pero es otra herramienta que configurar); exponer las 3 instancias sin balanceador (no reproduce el escenario del incidente).
- **Decisión:** nginx round-robin; `proxy_next_upstream` solo para error/timeout de conexión (nginx no reintenta POST por defecto). El reintento lo hace el canal con su Idempotency-Key.
- **Por qué:** reproduce el escenario real (cualquier instancia recibe cualquier solicitud o reenvío) con una configuración de pocas líneas; si el balanceador reintentara un POST, podría duplicar la operación sin que el canal lo sepa.
- **Consecuencias y trade-offs:** nginx guarda las IP de los contenedores al arrancar: si se recrea una instancia hay que reiniciarlo (observado; R-13).
- **Dónde se ve:** `nginx.conf`.

### D-30 Cliente HTTP del JDK forzado a HTTP/1.1
- **Tema:** stack
- **Contexto:** con el cliente del JDK y HTTP/2 por defecto, cada conexión intenta un *upgrade* h2c; contra WireMock falló la renovación del token.
- **Alternativas consideradas:** Apache HttpClient 5 (dependencia extra); `HttpURLConnection` (falla con 401 en POST en modo *streaming*).
- **Decisión:** `JdkClientHttpRequestFactory` con `HTTP_1_1`, timeout de conexión de 2 s y de lectura de 10 s (el registro es asíncrono, puede esperar el p99 de 8 s).
- **Por qué:** viene con el JDK (sin dependencias), Spring lo soporta directamente y con HTTP/1.1 la prueba de contrato pasó; un RVP REST no gana nada con HTTP/2 a ≤ 4 solicitudes/s.
- **Consecuencias y trade-offs:** en Windows, con `%TEMP%` en ruta corta, el cliente del JDK necesita `-Djdk.net.unixdomain.tmpdir` (documentado en el README); se pierde la multiplexación de HTTP/2, irrelevante a este volumen.
- **Dónde se ve:** `ClienteRvp`.

### D-31 Las rechazadas también responden 201 y se guardan
- **Tema:** diseño
- **Contexto:** el contrato define 201 con `estado RECHAZADO` y 4.3 pide registrar las rechazadas.
- **Alternativas consideradas:** 422 para rechazos de negocio (más REST, pero contradice el contrato de 4.2); 200 para RECHAZADO y 201 solo para EXPEDIDO (el canal tendría que distinguir dos códigos de éxito y el contrato fija 201); responder el rechazo sin guardarlo (incumple "las solicitudes rechazadas se registran" de 4.3 y se pierde la trazabilidad).
- **Decisión:** 201 con `numero=null`, sin vigencia, valores en 0 y `estadoRegistro=NO_APLICA`.
- **Por qué:** es lo que define el contrato, y guardar la fila deja auditoría de cada solicitud y hace que un reenvío con la misma Idempotency-Key devuelva el mismo rechazo.
- **Consecuencias y trade-offs:** el canal debe decidir el cobro por el campo `estado`, no por el código HTTP; la tabla `soat` también crece con los rechazos (con la carga, 240 de 246 filas nuevas fueron rechazos).
- **Dónde se ve:** `SoatServicio.expedir`, prueba `solicitud_rechazada_...`.

### D-32 Proceso: commits pequeños por capa y pruebas primero en el dominio
- **Tema:** proceso
- **Contexto:** 120 minutos; el enunciado revisa la historia de commits y fija la prioridad Parte 1 → Parte 2 → Parte 3.
- **Alternativas consideradas:** un solo commit al final (la historia no muestra cómo se construyó y no se puede revisar); commits por tiempo o "WIP" (pasos que no compilan, difíciles de revisar y de revertir); ramas por funcionalidad con pull requests (orden útil en equipo, pero sobrecarga para una persona en 2 horas).
- **Decisión:** commits pequeños en `main` por capa, en este orden: reglas + pruebas → API/persistencia → simulador → integración RVP → infraestructura/carga → documentos. Cada commit compila y pasa las pruebas.
- **Por qué:** el dominio primero da el mayor valor por minuto (es lo que más se evalúa en la Parte 1) y cada commit es un punto estable al que se puede volver.
- **Consecuencias y trade-offs:** antes de publicar se reescribió la historia para quitar el enunciado del repositorio y unificar el autor; los mensajes, el contenido y las fechas de autor se conservaron.
- **Dónde se ve:** `git log`.

### D-33 Lo que decidí NO hacer
- **Tema:** otro
- **Contexto:** el tiempo alcanza para las 3 partes obligatorias, no para todo lo deseable; el enunciado dice explícitamente que no se esperan más endpoints, despliegue ni proveedores reales.
- **Alternativas consideradas:** implementar parte de esto (restaba tiempo a las partes obligatorias y a este registro, que pesa tanto como la solución); omitirlo sin mencionarlo (no se podría defender en la sustentación ni quedaría como deuda visible).
- **Por qué:** se priorizó lo obligatorio y se dejó explícito lo que falta, con su riesgo en RIESGOS.md (R-01, R-02, R-18) y su plan en "Si tuviera más tiempo".
- **Consecuencias y trade-offs:** deuda conocida y registrada; cada punto remite a la decisión que lo justifica.
- **Decisión y por qué de cada punto:**
  - No implementé la anulación (lo pide el enunciado; quedó en GUIA-EXTENSION.md).
  - No usé Spring Security, OAuth2 ni JWT: no se pide integración con proveedores reales (D-19).
  - No agregué broker de mensajes ni Redis: PostgreSQL cubre cola, idempotencia y limitador con el volumen dado (D-08, D-09).
  - No agregué métricas Prometheus ni trazas: Actuator `health` está expuesto; la observabilidad completa queda en "más tiempo".
  - No implementé cotización por lote para flotas: más endpoints de los pedidos.
  - No consulté el RVP antes de expedir (D-07).
- **Dónde se ve:** RIESGOS.md, GUIA-EXTENSION.md y la sección "Si tuviera más tiempo" de este documento.

## Qué probé, qué no y por qué

**Probé (automatizado, `./mvnw test`, 58 pruebas):**
- Cada regla de 4.3 con los datos semilla y fecha fija, incluidos los casos límite: renovación el primer día de la ventana, cruce a tarifa 2027 con antigüedad 10, vencimiento hoy, antigüedad negativa, 29 de febrero y redondeos.
- Los 3 endpoints sobre PostgreSQL real: 201/400/401/404/422, rechazos guardados, consultas que no escriben.
- Idempotencia con reenvíos **concurrentes** y expediciones concurrentes de la misma placa.
- Cifrado en la BD y ausencia de PII en logs y errores.
- Contrato del RVP: lo que enviamos y cómo clasificamos cada respuesta.
- Política de reintentos y worker de punta a punta (503 que sí registró → 409, superposición, 429).

**Probé (manual / no funcional):**
- Entorno de 3 instancias + nginx + simulador: expedición → PENDIENTE → reintento tras 503 en otra instancia → REGISTRADO; HQN215 → REVISION_MANUAL.
- Carga: pico combinado de 2 min con umbrales cumplidos y 0 rechazos 429 en el simulador.

**No probé:**
- Volumen real (14,6 M de SOAT, 9,8 M de vehículos): no había tiempo para generar datos sintéticos; los planes de consulta se apoyan en índices (R-14).
- Caída de una instancia en plena carga, ni caída de la BD.
- Expiración real del plazo de 24 h de punta a punta (sí está en la prueba unitaria de la política).
- Contra el RVP real o su sandbox (R-04).

## Lo que dejé fuera y por qué
- **POST /soat/{numero}/anulacion**: el enunciado pide solo la guía.
- **Reproceso de los 4.380 SOAT del incidente y de las 214 placas duplicadas**: es una operación de datos sobre soat-legacy; queda descrito en INCIDENTE.md §7.
- **Purga de `idempotencia`, `lock_timeout` y bloqueo de `SOAT_RELOJ_FIJO` en producción**: priorizados por debajo de las 3 partes obligatorias (R-07, R-09, R-10).

## Si tuviera más tiempo
1. Métricas (tamaño y edad de la cola PENDIENTE, 429 recibidos, permisos negados, latencia del RVP) y alertas sobre REVISION_MANUAL.
2. Prueba de carga con millones de filas sintéticas y caos (matar una instancia y el simulador durante la carga).
3. `lock_timeout`/`statement_timeout` y 503 con `Retry-After`.
4. Gestión de claves con KMS/Vault y rotación con re-cifrado.
5. Contrato compartido (OpenAPI/Pact) validado contra el sandbox de Conecta Tránsito.
6. Implementar la anulación siguiendo la guía.
7. Endpoint de cotización por lote para el portal empresarial, con ritmo controlado.
