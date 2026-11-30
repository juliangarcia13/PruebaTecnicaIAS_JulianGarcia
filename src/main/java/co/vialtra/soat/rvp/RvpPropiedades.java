package co.vialtra.soat.rvp;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "rvp")
public record RvpPropiedades(
        String url,
        String clientId,
        String clientSecret,
        String codigoAseguradora,
        double limitePorSegundo,
        int timeoutConexionMs,
        int timeoutLecturaMs,
        Registro registro) {

    public record Registro(
            boolean habilitado,
            long intervaloMs,
            int lote,
            Duration plazo,
            Duration backoffBase,
            Duration backoffMax) {
    }
}
