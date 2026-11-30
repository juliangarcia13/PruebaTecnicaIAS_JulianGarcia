package co.vialtra.rvpsim;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/** Implementa el contrato de la sección 4.2 en memoria. */
@RestController
public class RvpSimuladorControlador {

    private static final Logger log = LoggerFactory.getLogger(RvpSimuladorControlador.class);
    private static final Pattern NUMERO_VIALTRA = Pattern.compile("^VS\\d{11}$");
    static final Set<String> CAMPOS_REGISTRO = Set.of("codigoAseguradora", "numeroPoliza", "placa", "claseVehiculo",
            "inicioVigencia", "finVigencia", "tipoDocumentoTomador", "documentoTomador", "valorPrima");

    private final SimuladorPropiedades config;
    private final Map<String, Instant> tokens = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> polizasPorNumero = new LinkedHashMap<>();
    private final Deque<Long> ventana = new ArrayDeque<>();
    private final AtomicLong secuenciaRegistro = new AtomicLong(55_200_000);
    private final AtomicLong rechazadas429 = new AtomicLong();

    public RvpSimuladorControlador(SimuladorPropiedades config) {
        this.config = config;
    }

    @PostConstruct
    void cargarPolizasExistentes() {
        for (var p : config.getPolizasExistentes()) {
            Map<String, Object> poliza = new LinkedHashMap<>();
            poliza.put("registroId", "R-" + secuenciaRegistro.incrementAndGet());
            poliza.put("codigoAseguradora", p.getCodigoAseguradora());
            poliza.put("numeroPoliza", p.getNumeroPoliza());
            poliza.put("placa", p.getPlaca());
            poliza.put("claseVehiculo", p.getClaseVehiculo());
            poliza.put("inicioVigencia", p.getInicioVigencia().toString());
            poliza.put("finVigencia", p.getFinVigencia().toString());
            poliza.put("estado", "REGISTRADA");
            polizasPorNumero.put(p.getNumeroPoliza(), poliza);
        }
    }

    // ---------------- Contrato ----------------

    @PostMapping("/rvp/v1/token")
    public ResponseEntity<Map<String, Object>> token(@RequestBody Map<String, Object> cuerpo) {
        if (!permitido()) return limite();
        latencia();
        if (!config.getClientId().equals(cuerpo.get("clientId")) || !config.getClientSecret().equals(cuerpo.get("clientSecret"))) {
            return error(HttpStatus.UNAUTHORIZED, "CREDENCIALES_INVALIDAS");
        }
        String token = UUID.randomUUID().toString();
        tokens.put(token, Instant.now().plusSeconds(config.getTokenExpiraEnSeg()));
        return ResponseEntity.ok(Map.of("accessToken", token, "expiraEn", config.getTokenExpiraEnSeg()));
    }

    @PostMapping("/rvp/v1/polizas")
    public ResponseEntity<Map<String, Object>> registrar(@RequestHeader(value = "Authorization", required = false) String auth,
                                                         @RequestBody Map<String, Object> cuerpo) {
        if (!permitido()) return limite();
        if (!autorizado(auth)) return error(HttpStatus.UNAUTHORIZED, "TOKEN_INVALIDO");
        latencia();
        if (azar(config.getProbabilidad503())) return error(HttpStatus.SERVICE_UNAVAILABLE, "NO_DISPONIBLE");

        String invalido = validar(cuerpo);
        if (invalido != null) {
            return ResponseEntity.unprocessableEntity().body(Map.of("codigo", "DATOS_INVALIDOS", "detalle", invalido));
        }
        String numero = (String) cuerpo.get("numeroPoliza");
        synchronized (polizasPorNumero) {
            Map<String, Object> existente = polizasPorNumero.get(numero);
            if (existente != null) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("codigo", "POLIZA_DUPLICADA", "registroId", existente.get("registroId")));
            }
            LocalDate inicio = LocalDate.parse((String) cuerpo.get("inicioVigencia"));
            LocalDate fin = LocalDate.parse((String) cuerpo.get("finVigencia"));
            for (Map<String, Object> p : polizasPorNumero.values()) {
                if (p.get("placa").equals(cuerpo.get("placa")) && "REGISTRADA".equals(p.get("estado"))
                        && !inicio.isAfter(LocalDate.parse((String) p.get("finVigencia")))
                        && !fin.isBefore(LocalDate.parse((String) p.get("inicioVigencia")))) {
                    return ResponseEntity.unprocessableEntity().body(Map.of(
                            "codigo", "SUPERPOSICION_VIGENCIA",
                            "numeroPolizaExistente", p.get("numeroPoliza"),
                            "codigoAseguradoraExistente", p.get("codigoAseguradora"),
                            "finVigenciaExistente", p.get("finVigencia")));
                }
            }
            Map<String, Object> poliza = new LinkedHashMap<>(cuerpo);
            poliza.remove("documentoTomador"); // el simulador no necesita conservar el documento
            poliza.put("registroId", "R-" + secuenciaRegistro.incrementAndGet());
            poliza.put("estado", "REGISTRADA");
            polizasPorNumero.put(numero, poliza);
            log.info("rvpsim.registrada numeroPoliza={} registroId={}", numero, poliza.get("registroId"));
            if (azar(config.getProbabilidad503TrasRegistrar())) {
                // Quedó registrada pero el cliente recibe 503: debe reintentar y obtener 409 con el registroId
                return error(HttpStatus.SERVICE_UNAVAILABLE, "NO_DISPONIBLE");
            }
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("registroId", poliza.get("registroId"), "estado", "REGISTRADA"));
        }
    }

    @GetMapping("/rvp/v1/polizas")
    public ResponseEntity<?> consultar(@RequestHeader(value = "Authorization", required = false) String auth,
                                       @RequestParam(required = false) String numeroPoliza,
                                       @RequestParam(required = false) String placa) {
        if (!permitido()) return limite();
        if (!autorizado(auth)) return error(HttpStatus.UNAUTHORIZED, "TOKEN_INVALIDO");
        latencia();
        synchronized (polizasPorNumero) {
            List<Map<String, Object>> resultado = new ArrayList<>();
            for (Map<String, Object> p : polizasPorNumero.values()) {
                if ((numeroPoliza != null && numeroPoliza.equals(p.get("numeroPoliza")))
                        || (placa != null && placa.equals(p.get("placa")))) {
                    resultado.add(p);
                }
            }
            return ResponseEntity.ok(resultado);
        }
    }

    @PostMapping("/rvp/v1/polizas/{numeroPoliza}/anulacion")
    public ResponseEntity<Map<String, Object>> anular(@RequestHeader(value = "Authorization", required = false) String auth,
                                                      @PathVariable String numeroPoliza,
                                                      @RequestBody(required = false) Map<String, Object> cuerpo) {
        if (!permitido()) return limite();
        if (!autorizado(auth)) return error(HttpStatus.UNAUTHORIZED, "TOKEN_INVALIDO");
        latencia();
        synchronized (polizasPorNumero) {
            Map<String, Object> p = polizasPorNumero.get(numeroPoliza);
            if (p == null) return error(HttpStatus.NOT_FOUND, "NO_EXISTE");
            LocalDate hoy = LocalDate.now(ZoneId.of("America/Bogota"));
            if (!hoy.isBefore(LocalDate.parse((String) p.get("inicioVigencia")))) {
                return error(HttpStatus.UNPROCESSABLE_ENTITY, "VIGENCIA_INICIADA");
            }
            p.put("estado", "ANULADA");
            return ResponseEntity.accepted().body(Map.of("numeroPoliza", numeroPoliza, "estado", "ANULADA"));
        }
    }

    // ---------------- Administración del simulador (no es parte del contrato) ----------------

    @PutMapping("/sim/configuracion")
    public Map<String, Object> configurar(@RequestBody Map<String, Number> cambios) {
        if (cambios.containsKey("limitePorSegundo")) config.setLimitePorSegundo(cambios.get("limitePorSegundo").intValue());
        if (cambios.containsKey("latenciaMinMs")) config.setLatenciaMinMs(cambios.get("latenciaMinMs").longValue());
        if (cambios.containsKey("latenciaMaxMs")) config.setLatenciaMaxMs(cambios.get("latenciaMaxMs").longValue());
        if (cambios.containsKey("probabilidadLenta")) config.setProbabilidadLenta(cambios.get("probabilidadLenta").doubleValue());
        if (cambios.containsKey("probabilidad503")) config.setProbabilidad503(cambios.get("probabilidad503").doubleValue());
        if (cambios.containsKey("probabilidad503TrasRegistrar")) config.setProbabilidad503TrasRegistrar(cambios.get("probabilidad503TrasRegistrar").doubleValue());
        return estadisticas();
    }

    @GetMapping("/sim/estadisticas")
    public Map<String, Object> estadisticas() {
        synchronized (polizasPorNumero) {
            return Map.of("polizas", polizasPorNumero.size(), "rechazadas429", rechazadas429.get(),
                    "limitePorSegundo", config.getLimitePorSegundo(), "probabilidad503", config.getProbabilidad503());
        }
    }

    // ---------------- Utilidades ----------------

    /** Ventana deslizante de 1 s para todas las operaciones (una sola aseguradora en el simulador). */
    private boolean permitido() {
        long ahora = System.nanoTime();
        synchronized (ventana) {
            while (!ventana.isEmpty() && ahora - ventana.peekFirst() >= 1_000_000_000L) {
                ventana.pollFirst();
            }
            if (ventana.size() >= config.getLimitePorSegundo()) {
                rechazadas429.incrementAndGet();
                return false;
            }
            ventana.addLast(ahora);
            return true;
        }
    }

    private boolean autorizado(String auth) {
        if (auth == null || !auth.startsWith("Bearer ")) return false;
        Instant expira = tokens.get(auth.substring(7));
        return expira != null && Instant.now().isBefore(expira);
    }

    private static String validar(Map<String, Object> c) {
        if (!CAMPOS_REGISTRO.containsAll(c.keySet())) return "campos fuera del contrato";
        for (String campo : CAMPOS_REGISTRO) {
            if (c.get(campo) == null || c.get(campo).toString().isBlank()) return "falta " + campo;
        }
        if (!NUMERO_VIALTRA.matcher(c.get("numeroPoliza").toString()).matches()) return "numeroPoliza";
        if (!Set.of("MOTO", "AUTOMOVIL").contains(c.get("claseVehiculo"))) return "claseVehiculo";
        if (!Set.of("CC", "CE", "NIT", "PA").contains(c.get("tipoDocumentoTomador"))) return "tipoDocumentoTomador";
        if (!(c.get("valorPrima") instanceof Number n) || n.longValue() <= 0) return "valorPrima";
        try {
            LocalDate inicio = LocalDate.parse(c.get("inicioVigencia").toString());
            LocalDate fin = LocalDate.parse(c.get("finVigencia").toString());
            if (fin.isBefore(inicio)) return "vigencia";
        } catch (DateTimeParseException e) {
            return "fechas";
        }
        return null;
    }

    private void latencia() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        long ms = azar(config.getProbabilidadLenta())
                ? config.getLatenciaLentaMs()
                : r.nextLong(config.getLatenciaMinMs(), Math.max(config.getLatenciaMinMs() + 1, config.getLatenciaMaxMs()));
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean azar(double p) {
        return p > 0 && ThreadLocalRandom.current().nextDouble() < p;
    }

    private ResponseEntity<Map<String, Object>> limite() {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "1")
                .body(Map.of("codigo", "LIMITE_EXCEDIDO", "limite", config.getLimitePorSegundo() + "/s"));
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String codigo) {
        return ResponseEntity.status(status).body(Map.of("codigo", codigo));
    }
}
