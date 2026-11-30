package co.vialtra.soat.rvp;

import co.vialtra.soat.BaseIntegracion;
import co.vialtra.soat.persistencia.SoatRegistro;
import co.vialtra.soat.servicio.SoatServicio;
import co.vialtra.soat.servicio.SolicitudExpedicion;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Duration;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Flujo completo: expedición -> cola PENDIENTE -> worker -> limitador -> RVP (WireMock) -> estado final en la BD.
 */
class RegistroRvpIntegracionTest extends BaseIntegracion {

    static final WireMockServer RVP = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        RVP.start();
    }

    @DynamicPropertySource
    static void rvp(DynamicPropertyRegistry registry) {
        registry.add("rvp.url", RVP::baseUrl);
        registry.add("rvp.registro.habilitado", () -> "true");
        registry.add("rvp.registro.intervalo-ms", () -> "50");
        registry.add("rvp.registro.backoff-base", () -> "PT0.1S");
        registry.add("rvp.limite-por-segundo", () -> "20");
    }

    @AfterAll
    static void detener() {
        RVP.stop();
    }

    @Autowired
    SoatServicio servicio;

    @BeforeEach
    void stubs() {
        RVP.resetAll();
        RVP.stubFor(post("/rvp/v1/token").willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBody("{\"accessToken\":\"tok\",\"expiraEn\":900}")));
    }

    SoatRegistro expedir(String placa) {
        return servicio.expedir("app", UUID.randomUUID(), new SolicitudExpedicion(placa, null, "CC", "1094338120",
                "Tomador Prueba", "3204417785", "tomador@correo.com"));
    }

    SoatRegistro esperarEstado(String numero, String estado) {
        await().atMost(Duration.ofSeconds(10)).until(() -> estado.equals(servicio.consultar(numero).estadoRegistro()));
        return servicio.consultar(numero);
    }

    @Test
    void registra_y_guarda_el_registro_id() {
        RVP.stubFor(post("/rvp/v1/polizas").willReturn(aResponse().withStatus(201)
                .withHeader("Content-Type", "application/json").withBody("{\"registroId\":\"R-1\",\"estado\":\"REGISTRADA\"}")));

        SoatRegistro soat = esperarEstado(expedir("KDM93F").numero(), "REGISTRADO");
        assertThat(soat.registroId()).isEqualTo("R-1");
    }

    @Test
    void tras_503_que_si_registro_el_reintento_recibe_409_y_queda_registrado() {
        // Reproduce VS26000431187: el RVP registró pero respondió error; el reintento con el MISMO número no duplica
        RVP.stubFor(post("/rvp/v1/polizas").inScenario("incierto").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503)).willSetStateTo("registrada"));
        RVP.stubFor(post("/rvp/v1/polizas").inScenario("incierto").whenScenarioStateIs("registrada")
                .willReturn(aResponse().withStatus(409).withHeader("Content-Type", "application/json")
                        .withBody("{\"codigo\":\"POLIZA_DUPLICADA\",\"registroId\":\"R-55120933\"}")));

        SoatRegistro soat = esperarEstado(expedir("KDM93F").numero(), "REGISTRADO");
        assertThat(soat.registroId()).isEqualTo("R-55120933");
        assertThat(soat.registroIntentos()).isEqualTo(2);
        RVP.verify(2, postRequestedFor(urlEqualTo("/rvp/v1/polizas")));
    }

    @Test
    void superposicion_con_otra_aseguradora_queda_en_revision_manual() {
        RVP.stubFor(post("/rvp/v1/polizas").willReturn(aResponse().withStatus(422)
                .withHeader("Content-Type", "application/json").withBody("""
                        {"codigo":"SUPERPOSICION_VIGENCIA","numeroPolizaExistente":"PA26000877120",
                         "codigoAseguradoraExistente":"PAC02","finVigenciaExistente":"2027-02-14"}""")));

        SoatRegistro soat = esperarEstado(expedir("HQN215").numero(), "REVISION_MANUAL");
        assertThat(soat.registroDetalle()).contains("PA26000877120");
    }

    @Test
    void ante_429_reintenta_sin_perder_el_soat() {
        RVP.stubFor(post("/rvp/v1/polizas").inScenario("limite").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1")).willSetStateTo("libre"));
        RVP.stubFor(post("/rvp/v1/polizas").inScenario("limite").whenScenarioStateIs("libre")
                .willReturn(aResponse().withStatus(201).withHeader("Content-Type", "application/json")
                        .withBody("{\"registroId\":\"R-2\",\"estado\":\"REGISTRADA\"}")));

        SoatRegistro soat = esperarEstado(expedir("KDM93F").numero(), "REGISTRADO");
        assertThat(soat.registroId()).isEqualTo("R-2");
    }
}
