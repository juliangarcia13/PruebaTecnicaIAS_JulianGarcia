package co.vialtra.soat.api;

import co.vialtra.soat.BaseIntegracion;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/** Los 3 endpoints de punta a punta sobre PostgreSQL, con la fecha fijada en 2026-11-30 (hora de Colombia). */
@ExtendWith(OutputCaptureExtension.class)
class SoatApiIntegracionTest extends BaseIntegracion {

    static final String TOKEN_APP = "token-prueba-app-0001";
    static final String TOKEN_PORTAL = "token-prueba-portal-0001";
    static final String DOCUMENTO = "1094338120";
    static final String CELULAR = "3204417785";
    static final String CORREO = "yeison.ml@correo.com";
    static final String NOMBRE = "Yeison Andrés Mosquera Lara";

    @Autowired
    ObjectMapper json;

    @Autowired
    TestRestTemplate rest;

    record Resp(int status, JsonNode cuerpo, String texto) {
    }

    Resp get(String ruta, String token) throws Exception {
        HttpHeaders h = new HttpHeaders();
        if (token != null) {
            h.setBearerAuth(token);
        }
        return enviar(ruta, HttpMethod.GET, new HttpEntity<>(h));
    }

    Resp post(String token, String clave, String cuerpo) throws Exception {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        h.set("Idempotency-Key", clave);
        h.setContentType(MediaType.APPLICATION_JSON);
        return enviar("/soat", HttpMethod.POST, new HttpEntity<>(cuerpo, h));
    }

    Resp enviar(String ruta, HttpMethod metodo, HttpEntity<?> entidad) throws Exception {
        ResponseEntity<String> resp = rest.exchange(ruta, metodo, entidad, String.class);
        String texto = resp.getBody() == null ? "" : resp.getBody();
        JsonNode nodo = texto.isBlank() ? null : json.readTree(texto);
        return new Resp(resp.getStatusCode().value(), nodo, texto);
    }

    static String cuerpo(String placa, String fechaInicio, String celular) {
        String fecha = fechaInicio == null ? "" : "\"fechaInicio\":\"" + fechaInicio + "\",";
        return """
                {"placa":"%s",%s"tomador":{"tipoDocumento":"CC","documento":"%s","nombre":"%s",
                 "celular":"%s","correo":"%s"}}""".formatted(placa, fecha, DOCUMENTO, NOMBRE, celular, CORREO);
    }

    long filasSoat() {
        return jdbc.sql("SELECT count(*) FROM soat").query(Long.class).single();
    }

    // ---------------- Autenticación ----------------

    @Test
    void sin_token_o_con_token_invalido_responde_401() throws Exception {
        assertThat(get("/vehiculos/KDM93F/cotizacion-soat", null).status()).isEqualTo(401);
        assertThat(get("/vehiculos/KDM93F/cotizacion-soat", "otro-token-cualquiera").status()).isEqualTo(401);
        assertThat(get("/soat/VS26000002917", null).status()).isEqualTo(401);
    }

    // ---------------- Cotización ----------------

    @Test
    void cotizacion_liquida_sin_escribir_nada() throws Exception {
        long antes = filasSoat();
        Resp r = get("/vehiculos/KDM93F/cotizacion-soat", TOKEN_PORTAL);

        assertThat(r.status()).isEqualTo(200);
        assertThat(r.cuerpo().get("estado").asText()).isEqualTo("EXPEDIDO");
        assertThat(r.cuerpo().get("inicioVigencia").asText()).isEqualTo("2026-11-30");
        assertThat(r.cuerpo().get("finVigencia").asText()).isEqualTo("2027-11-29");
        assertThat(r.cuerpo().get("anioTarifa").asInt()).isEqualTo(2026);
        assertThat(r.cuerpo().get("total").asLong()).isEqualTo(470_500);
        assertThat(filasSoat()).isEqualTo(antes);
    }

    @Test
    void cotizacion_con_soat_vigente_se_rechaza() throws Exception {
        Resp r = get("/vehiculos/GBX730/cotizacion-soat", TOKEN_PORTAL);
        assertThat(r.cuerpo().get("estado").asText()).isEqualTo("RECHAZADO");
        assertThat(r.cuerpo().get("motivoRechazo").asText()).isEqualTo("SOAT_VIGENTE");
        assertThat(r.cuerpo().get("total").asLong()).isZero();
    }

    @Test
    void cotizacion_placa_inexistente_404_y_fecha_mal_formada_400() throws Exception {
        assertThat(get("/vehiculos/ZZZ999/cotizacion-soat", TOKEN_APP).status()).isEqualTo(404);
        assertThat(get("/vehiculos/KDM93F/cotizacion-soat?fechaInicio=30-11-2026", TOKEN_APP).status()).isEqualTo(400);
    }

    // ---------------- Expedición ----------------

    @Test
    void expide_asigna_numero_consecutivo_y_queda_pendiente_de_registro() throws Exception {
        Resp r = post(TOKEN_APP, UUID.randomUUID().toString(), cuerpo("KDM93F", null, CELULAR));

        assertThat(r.status()).isEqualTo(201);
        assertThat(r.cuerpo().get("estado").asText()).isEqualTo("EXPEDIDO");
        assertThat(r.cuerpo().get("numero").asText()).isEqualTo("VS26000214877");
        assertThat(r.cuerpo().get("total").asLong()).isEqualTo(470_500);
        assertThat(r.cuerpo().get("estadoRegistro").asText()).isEqualTo("PENDIENTE");

        Resp consulta = get("/soat/VS26000214877", TOKEN_APP);
        assertThat(consulta.status()).isEqualTo(200);
        assertThat(consulta.cuerpo().get("placa").asText()).isEqualTo("KDM93F");
        assertThat(consulta.cuerpo().get("documentoTomador").asText()).isEqualTo("******8120");
        assertThat(consulta.cuerpo().get("registroId").isNull()).isTrue();
        assertThat(consulta.texto()).doesNotContain(CELULAR).doesNotContain(CORREO);
    }

    @Test
    void solicitud_rechazada_se_guarda_sin_numero_ni_vigencia_y_en_cero() throws Exception {
        Resp r = post(TOKEN_APP, UUID.randomUUID().toString(), cuerpo("RPS771", null, CELULAR));

        assertThat(r.status()).isEqualTo(201);
        assertThat(r.cuerpo().get("estado").asText()).isEqualTo("RECHAZADO");
        assertThat(r.cuerpo().get("motivoRechazo").asText()).isEqualTo("MATRICULA_CANCELADA");
        assertThat(r.cuerpo().get("numero").isNull()).isTrue();
        assertThat(r.cuerpo().get("inicioVigencia").isNull()).isTrue();
        assertThat(r.cuerpo().get("total").asLong()).isZero();
        assertThat(r.cuerpo().get("estadoRegistro").asText()).isEqualTo("NO_APLICA");
        assertThat(jdbc.sql("SELECT count(*) FROM soat WHERE placa='RPS771'").query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void validaciones_400_404_y_consulta_404() throws Exception {
        assertThat(post(TOKEN_APP, UUID.randomUUID().toString(), cuerpo("KDM93F", null, "320441")).status()).isEqualTo(400);
        assertThat(post(TOKEN_APP, "no-es-uuid", cuerpo("KDM93F", null, CELULAR)).status()).isEqualTo(400);
        assertThat(post(TOKEN_APP, UUID.randomUUID().toString(), "{\"placa\":").status()).isEqualTo(400);
        assertThat(post(TOKEN_APP, UUID.randomUUID().toString(), cuerpo("ZZZ999", null, CELULAR)).status()).isEqualTo(404);
        assertThat(get("/soat/VS26999999999", TOKEN_APP).status()).isEqualTo(404);
    }

    @Test
    void error_de_validacion_no_devuelve_el_valor_recibido() throws Exception {
        Resp r = post(TOKEN_APP, UUID.randomUUID().toString(), cuerpo("KDM93F", null, "32044177X5"));
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.texto()).contains("tomador.celular").doesNotContain("32044177X5").doesNotContain(DOCUMENTO);
    }

    // ---------------- Idempotencia ----------------

    @Test
    void reenvio_con_la_misma_clave_devuelve_el_mismo_soat_sin_duplicar() throws Exception {
        String clave = UUID.randomUUID().toString();
        Resp primera = post(TOKEN_APP, clave, cuerpo("KDM93F", null, CELULAR));
        Resp reenvio = post(TOKEN_APP, clave, cuerpo("KDM93F", null, CELULAR));

        assertThat(reenvio.status()).isEqualTo(201);
        assertThat(reenvio.cuerpo().get("id").asText()).isEqualTo(primera.cuerpo().get("id").asText());
        assertThat(reenvio.cuerpo().get("numero").asText()).isEqualTo(primera.cuerpo().get("numero").asText());
        assertThat(jdbc.sql("SELECT count(*) FROM soat WHERE placa='KDM93F' AND canal='app'").query(Long.class).single())
                .isEqualTo(1);
    }

    @Test
    void misma_clave_con_otro_cuerpo_responde_422() throws Exception {
        String clave = UUID.randomUUID().toString();
        post(TOKEN_APP, clave, cuerpo("KDM93F", null, CELULAR));
        Resp otra = post(TOKEN_APP, clave, cuerpo("KDM93F", null, "3001112233"));
        assertThat(otra.status()).isEqualTo(422);
        assertThat(otra.cuerpo().get("codigo").asText()).isEqualTo("IDEMPOTENCY_KEY_REUTILIZADA");
    }

    @Test
    void reenvios_concurrentes_con_la_misma_clave_producen_un_solo_soat() throws Exception {
        // Caso MTU84E: el canal corta y reenvía con la misma clave mientras la primera sigue en curso
        String clave = UUID.randomUUID().toString();
        List<Resp> respuestas = enParalelo(8, () -> post(TOKEN_APP, clave, cuerpo("KDM93F", null, CELULAR)));

        assertThat(respuestas).allSatisfy(r -> assertThat(r.status()).isEqualTo(201));
        assertThat(respuestas.stream().map(r -> r.cuerpo().get("numero").asText()).distinct()).hasSize(1);
        assertThat(jdbc.sql("SELECT count(*) FROM soat WHERE placa='KDM93F' AND canal='app'").query(Long.class).single())
                .isEqualTo(1);
    }

    @Test
    void solicitudes_concurrentes_de_la_misma_placa_con_claves_distintas_expiden_solo_uno() throws Exception {
        List<Resp> respuestas = enParalelo(6,
                () -> post(TOKEN_APP, UUID.randomUUID().toString(), cuerpo("NWK604", null, CELULAR)));

        assertThat(respuestas.stream().filter(r -> "EXPEDIDO".equals(r.cuerpo().get("estado").asText()))).hasSize(1);
        assertThat(respuestas.stream().filter(r -> "SOAT_VIGENTE".equals(r.cuerpo().get("motivoRechazo").asText())))
                .hasSize(5);
    }

    // ---------------- Datos sensibles ----------------

    @Test
    void documento_y_celular_se_guardan_cifrados_y_no_aparecen_en_logs(CapturedOutput salida) throws Exception {
        post(TOKEN_APP, UUID.randomUUID().toString(), cuerpo("KDM93F", null, CELULAR));

        var fila = jdbc.sql("SELECT documento_cifrado, celular_cifrado FROM soat WHERE placa='KDM93F' AND canal='app'")
                .query((rs, i) -> List.of(rs.getString(1), rs.getString(2))).single();
        assertThat(fila).allSatisfy(v -> assertThat(v).startsWith("v1.").doesNotContain(DOCUMENTO).doesNotContain(CELULAR));
        assertThat(salida.getAll()).doesNotContain(DOCUMENTO, CELULAR, CORREO, NOMBRE);
    }

    private List<Resp> enParalelo(int n, Callable<Resp> tarea) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            List<Future<Resp>> futuros = pool.invokeAll(java.util.Collections.nCopies(n, tarea));
            List<Resp> resultado = new java.util.ArrayList<>();
            for (Future<Resp> f : futuros) {
                resultado.add(f.get());
            }
            return resultado;
        } finally {
            pool.shutdown();
        }
    }
}
