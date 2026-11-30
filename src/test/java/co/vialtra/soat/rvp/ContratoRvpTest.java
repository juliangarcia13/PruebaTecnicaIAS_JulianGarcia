package co.vialtra.soat.rvp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prueba de contrato del lado consumidor: verifica que las llamadas de {@link ClienteRvp} cumplen el contrato del
 * RVP de la sección 4.2 (rutas, encabezados, campos exactos y formatos) y que cada respuesta documentada del RVP se
 * clasifica bien. El RVP se reemplaza por WireMock, que registra lo que realmente se envió.
 */
class ContratoRvpTest {

    /** Campos del contrato de POST /rvp/v1/polizas, ni uno más ni uno menos. */
    static final Set<String> CAMPOS_CONTRATO = Set.of("codigoAseguradora", "numeroPoliza", "placa", "claseVehiculo",
            "inicioVigencia", "finVigencia", "tipoDocumentoTomador", "documentoTomador", "valorPrima");

    static WireMockServer rvp;
    final ObjectMapper json = Jackson2ObjectMapperBuilder.json().build();
    final AtomicInteger permisosUsados = new AtomicInteger();
    final AtomicBoolean hayCupo = new AtomicBoolean(true);
    ClienteRvp cliente;

    @BeforeAll
    static void iniciar() {
        rvp = new WireMockServer(wireMockConfig().dynamicPort());
        rvp.start();
    }

    @AfterAll
    static void detener() {
        rvp.stop();
    }

    @BeforeEach
    void preparar() {
        rvp.resetAll();
        rvp.stubFor(post("/rvp/v1/token").willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"accessToken\":\"tok-123\",\"expiraEn\":900}")));
        RvpPropiedades props = new RvpPropiedades(rvp.baseUrl(), "VIA01-cliente", "secreto-cliente", "VIA01",
                3, 1000, 800, null);
        LimitadorRvp limitador = () -> {
            if (!hayCupo.get()) return false;
            permisosUsados.incrementAndGet();
            return true;
        };
        cliente = new ClienteRvp(props, limitador,
                RestClient.builder().messageConverters(c -> c.add(0, new MappingJackson2HttpMessageConverter(json))));
    }

    static SolicitudRegistroRvp solicitud(String numero) {
        return new SolicitudRegistroRvp("VIA01", numero, "KDM93F", "MOTO",
                LocalDate.parse("2026-11-30"), LocalDate.parse("2027-11-29"), "CC", "1094338120", 312_400);
    }

    void responderRegistro(int status, String cuerpo) {
        rvp.stubFor(post("/rvp/v1/polizas").willReturn(aResponse().withStatus(status)
                .withHeader("Content-Type", "application/json").withBody(cuerpo)));
    }

    // ---------------- Lo que enviamos cumple el contrato ----------------

    @Test
    void solicitud_de_token_cumple_el_contrato() {
        responderRegistro(201, "{\"registroId\":\"R-1\",\"estado\":\"REGISTRADA\"}");
        cliente.registrar(solicitud("VS26000214877"));

        rvp.verify(1, postRequestedFor(urlEqualTo("/rvp/v1/token"))
                .withHeader("Content-Type", equalTo("application/json"))
                .withRequestBody(equalToJson("{\"clientId\":\"VIA01-cliente\",\"clientSecret\":\"secreto-cliente\"}")));
    }

    @Test
    void solicitud_de_registro_cumple_el_contrato() throws Exception {
        responderRegistro(201, "{\"registroId\":\"R-1\",\"estado\":\"REGISTRADA\"}");
        cliente.registrar(solicitud("VS26000214877"));

        List<LoggedRequest> registros = rvp.findAll(postRequestedFor(urlEqualTo("/rvp/v1/polizas")));
        assertThat(registros).hasSize(1);
        LoggedRequest req = registros.get(0);
        assertThat(req.getHeader("Authorization")).isEqualTo("Bearer tok-123");
        assertThat(req.getHeader("Content-Type")).startsWith("application/json");

        JsonNode cuerpo = json.readTree(req.getBodyAsString());
        Set<String> campos = new HashSet<>();
        cuerpo.fieldNames().forEachRemaining(campos::add);
        assertThat(campos).as("solo los campos del contrato (sin nombre, celular ni correo)").isEqualTo(CAMPOS_CONTRATO);

        assertThat(cuerpo.get("codigoAseguradora").asText()).isEqualTo("VIA01");
        assertThat(cuerpo.get("numeroPoliza").asText()).hasSize(13).matches("^VS\\d{2}\\d{9}$");
        assertThat(cuerpo.get("claseVehiculo").asText()).isIn("MOTO", "AUTOMOVIL");
        assertThat(cuerpo.get("tipoDocumentoTomador").asText()).isIn("CC", "CE", "NIT", "PA");
        assertThat(cuerpo.get("inicioVigencia").asText()).matches("^\\d{4}-\\d{2}-\\d{2}$");
        assertThat(cuerpo.get("finVigencia").asText()).matches("^\\d{4}-\\d{2}-\\d{2}$");
        assertThat(cuerpo.get("valorPrima").isIntegralNumber()).isTrue();
        assertThat(cuerpo.get("valorPrima").asLong()).isEqualTo(312_400);
    }

    @Test
    void el_token_se_reutiliza_entre_registros() {
        responderRegistro(201, "{\"registroId\":\"R-1\",\"estado\":\"REGISTRADA\"}");
        cliente.registrar(solicitud("VS26000214877"));
        cliente.registrar(solicitud("VS26000214878"));
        cliente.registrar(solicitud("VS26000214879"));

        rvp.verify(1, postRequestedFor(urlEqualTo("/rvp/v1/token")));
        rvp.verify(3, postRequestedFor(urlEqualTo("/rvp/v1/polizas")));
        assertThat(permisosUsados.get()).as("cada llamada (token incluido) consume cuota").isEqualTo(4);
    }

    @Test
    void sin_cupo_no_se_llama_al_rvp() {
        hayCupo.set(false);
        assertThat(cliente.registrar(solicitud("VS26000214877"))).isInstanceOf(ResultadoRvp.SinCupo.class);
        assertThat(rvp.getAllServeEvents()).isEmpty();
    }

    // ---------------- Cada respuesta del contrato se clasifica bien ----------------

    @Test
    void respuesta_201_registrada() {
        responderRegistro(201, "{\"registroId\":\"R-55120933\",\"estado\":\"REGISTRADA\"}");
        assertThat(cliente.registrar(solicitud("VS26000214877"))).isEqualTo(new ResultadoRvp.Registrada("R-55120933"));
    }

    @Test
    void respuesta_409_poliza_duplicada_trae_el_registro_existente() {
        responderRegistro(409, "{\"codigo\":\"POLIZA_DUPLICADA\",\"registroId\":\"R-55120933\"}");
        assertThat(cliente.registrar(solicitud("VS26000214877"))).isEqualTo(new ResultadoRvp.Duplicada("R-55120933"));
    }

    @Test
    void respuesta_422_superposicion_de_vigencia() {
        responderRegistro(422, """
                {"codigo":"SUPERPOSICION_VIGENCIA","numeroPolizaExistente":"PA26000877120",
                 "codigoAseguradoraExistente":"PAC02","finVigenciaExistente":"2027-02-14"}""");
        assertThat(cliente.registrar(solicitud("VS26000214877")))
                .isEqualTo(new ResultadoRvp.Superposicion("PA26000877120", "PAC02", "2027-02-14"));
    }

    @Test
    void respuesta_422_datos_invalidos() {
        responderRegistro(422, "{\"codigo\":\"DATOS_INVALIDOS\"}");
        assertThat(cliente.registrar(solicitud("VS26000214877"))).isInstanceOf(ResultadoRvp.DatosInvalidos.class);
    }

    @Test
    void respuesta_429_respeta_retry_after() {
        rvp.stubFor(post("/rvp/v1/polizas").willReturn(aResponse().withStatus(429).withHeader("Retry-After", "2")
                .withHeader("Content-Type", "application/json").withBody("{\"codigo\":\"LIMITE_EXCEDIDO\"}")));
        assertThat(cliente.registrar(solicitud("VS26000214877")))
                .isEqualTo(new ResultadoRvp.LimiteExcedido(Duration.ofSeconds(2)));
    }

    @Test
    void respuesta_503_y_timeout_son_inciertos() {
        responderRegistro(503, "{\"codigo\":\"NO_DISPONIBLE\"}");
        assertThat(cliente.registrar(solicitud("VS26000214877"))).isInstanceOf(ResultadoRvp.NoDisponible.class);

        rvp.stubFor(post("/rvp/v1/polizas").willReturn(aResponse().withStatus(201).withFixedDelay(1500)));
        assertThat(cliente.registrar(solicitud("VS26000214877")))
                .isEqualTo(new ResultadoRvp.NoDisponible("TIMEOUT_O_RED"));
    }

    @Test
    void respuesta_401_descarta_el_token_y_pide_otro() {
        responderRegistro(401, "{\"codigo\":\"TOKEN_INVALIDO\"}");
        assertThat(cliente.registrar(solicitud("VS26000214877"))).isInstanceOf(ResultadoRvp.NoAutorizado.class);
        cliente.registrar(solicitud("VS26000214877"));
        rvp.verify(2, postRequestedFor(urlEqualTo("/rvp/v1/token")));
    }

    @Test
    void token_rechazado_por_limite_no_intenta_el_registro() {
        rvp.stubFor(post("/rvp/v1/token").willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1")));
        assertThat(cliente.registrar(solicitud("VS26000214877"))).isInstanceOf(ResultadoRvp.LimiteExcedido.class);
        rvp.verify(0, postRequestedFor(urlEqualTo("/rvp/v1/polizas")));
    }
}
