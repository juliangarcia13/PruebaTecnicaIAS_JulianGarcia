package co.vialtra.soat.rvp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * Cliente del RVP (Conecta Tránsito). Diferencias con soat-legacy (ver INCIDENTE.md):
 * - el token se reutiliza hasta 60 s antes de vencer (legacy pedía uno por llamada: duplicaba el consumo de cuota);
 * - cada llamada pide permiso al limitador global y, si no hay cupo, no se hace;
 * - no reintenta aquí: devuelve un resultado clasificado y el reintento lo programa {@link PoliticaRegistro}
 *   con backoff (legacy reintentaba de inmediato hasta 3 veces ante 429, multiplicando el exceso).
 */
@Component
public class ClienteRvp {

    private static final Logger log = LoggerFactory.getLogger(ClienteRvp.class);
    private static final Duration MARGEN_TOKEN = Duration.ofSeconds(60);

    private final RestClient http;
    private final LimitadorRvp limitador;
    private final RvpPropiedades propiedades;
    private final Clock reloj = Clock.systemUTC();

    private record Token(String valor, Instant renovarDesde) {
    }

    private volatile Token token;

    public ClienteRvp(RvpPropiedades propiedades, LimitadorRvp limitador, RestClient.Builder builder) {
        this.propiedades = propiedades;
        this.limitador = limitador;
        HttpClient cliente = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1) // sin intento de upgrade h2c en cada conexión
                .connectTimeout(Duration.ofMillis(propiedades.timeoutConexionMs()))
                .build();
        JdkClientHttpRequestFactory fabrica = new JdkClientHttpRequestFactory(cliente);
        fabrica.setReadTimeout(Duration.ofMillis(propiedades.timeoutLecturaMs()));
        this.http = builder.baseUrl(propiedades.url()).requestFactory(fabrica).build();
    }

    public ResultadoRvp registrar(SolicitudRegistroRvp solicitud) {
        Token vigente = token;
        if (vigente == null || !reloj.instant().isBefore(vigente.renovarDesde())) {
            ResultadoRvp fallo = renovarToken();
            if (fallo != null) {
                return fallo;
            }
            vigente = token;
        }
        if (!limitador.intentarAdquirir()) {
            return new ResultadoRvp.SinCupo();
        }
        String valorToken = vigente.valor();
        try {
            return http.post().uri("/rvp/v1/polizas")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + valorToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(solicitud)
                    .exchange((req, res) -> clasificarRegistro(res.getStatusCode().value(), cuerpo(res), res.getHeaders()));
        } catch (ResourceAccessException e) {
            // Timeout o red: no sabemos si el RVP alcanzó a registrar. El reintento con el MISMO numeroPoliza
            // es seguro: si ya quedó, el RVP responde 409 POLIZA_DUPLICADA con el registroId.
            return new ResultadoRvp.NoDisponible("TIMEOUT_O_RED");
        }
    }

    private ResultadoRvp clasificarRegistro(int status, Map<?, ?> cuerpo, HttpHeaders encabezados) {
        String codigo = texto(cuerpo, "codigo");
        return switch (status) {
            case 200, 201 -> new ResultadoRvp.Registrada(texto(cuerpo, "registroId"));
            case 409 -> new ResultadoRvp.Duplicada(texto(cuerpo, "registroId"));
            case 422 -> "SUPERPOSICION_VIGENCIA".equals(codigo)
                    ? new ResultadoRvp.Superposicion(texto(cuerpo, "numeroPolizaExistente"),
                    texto(cuerpo, "codigoAseguradoraExistente"), texto(cuerpo, "finVigenciaExistente"))
                    : new ResultadoRvp.DatosInvalidos(codigo == null ? "DATOS_INVALIDOS" : codigo);
            case 429 -> new ResultadoRvp.LimiteExcedido(retryAfter(encabezados));
            case 401 -> {
                token = null;
                yield new ResultadoRvp.NoAutorizado();
            }
            default -> new ResultadoRvp.NoDisponible("HTTP_" + status);
        };
    }

    /** Un solo hilo renueva a la vez; la renovación también consume cuota del RVP. */
    private synchronized ResultadoRvp renovarToken() {
        Token actual = token;
        if (actual != null && reloj.instant().isBefore(actual.renovarDesde())) {
            return null; // otro hilo ya lo renovó
        }
        if (!limitador.intentarAdquirir()) {
            return new ResultadoRvp.SinCupo();
        }
        try {
            return http.post().uri("/rvp/v1/token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("clientId", propiedades.clientId(), "clientSecret", propiedades.clientSecret()))
                    .exchange((req, res) -> {
                        int status = res.getStatusCode().value();
                        Map<?, ?> cuerpo = cuerpo(res);
                        if (status == 200 && texto(cuerpo, "accessToken") != null) {
                            long expira = cuerpo.get("expiraEn") instanceof Number n ? n.longValue() : 900;
                            token = new Token(texto(cuerpo, "accessToken"),
                                    reloj.instant().plusSeconds(expira).minus(MARGEN_TOKEN));
                            log.info("rvp.token.renovado expiraEnSeg={}", expira);
                            return null;
                        }
                        if (status == 429) {
                            return new ResultadoRvp.LimiteExcedido(retryAfter(res.getHeaders()));
                        }
                        log.warn("rvp.token.fallo status={}", status);
                        return new ResultadoRvp.NoDisponible("TOKEN_HTTP_" + status);
                    });
        } catch (ResourceAccessException e) {
            return new ResultadoRvp.NoDisponible("TOKEN_TIMEOUT_O_RED");
        }
    }

    private static Map<?, ?> cuerpo(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse res) {
        try {
            Map<?, ?> m = res.bodyTo(Map.class);
            return m == null ? Map.of() : m;
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    private static String texto(Map<?, ?> m, String campo) {
        Object v = m.get(campo);
        return v == null ? null : v.toString();
    }

    private static Duration retryAfter(HttpHeaders h) {
        try {
            String v = h.getFirst(HttpHeaders.RETRY_AFTER);
            return v == null ? Duration.ofSeconds(1) : Duration.ofSeconds(Math.max(1, Long.parseLong(v.trim())));
        } catch (NumberFormatException e) {
            return Duration.ofSeconds(1);
        }
    }
}
