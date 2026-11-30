package co.vialtra.soat.rvp;

import java.time.Duration;
import java.time.Instant;
import java.util.function.DoubleSupplier;

/**
 * Decide qué hacer con un SOAT según el resultado del intento de registro. Función pura (salvo el jitter
 * inyectable) para probar cada rama sin red ni base de datos.
 *
 * - REGISTRADO: 201, o 409 (ya estaba: un intento anterior quedó hecho aunque respondió 503/timeout).
 * - REVISION_MANUAL: 422 DATOS_INVALIDOS, 422 SUPERPOSICION_VIGENCIA (supuesto S-03) o plazo de 24 h vencido.
 * - Reintento: 429 (espera Retry-After, no cuenta como intento), sin cupo local, 503/timeout/401
 *   (backoff exponencial con jitter, hasta el plazo).
 */
public class PoliticaRegistro {

    public sealed interface Decision {
    }

    public record Registrar(String registroId, String detalle) implements Decision {
    }

    public record RevisionManual(String detalle) implements Decision {
    }

    public record Reintentar(Instant cuando, boolean contarIntento, String detalle) implements Decision {
    }

    private static final Duration ESPERA_SIN_CUPO = Duration.ofMillis(400);

    private final Duration plazo;
    private final Duration backoffBase;
    private final Duration backoffMax;
    private final DoubleSupplier aleatorio;

    public PoliticaRegistro(Duration plazo, Duration backoffBase, Duration backoffMax, DoubleSupplier aleatorio) {
        this.plazo = plazo;
        this.backoffBase = backoffBase;
        this.backoffMax = backoffMax;
        this.aleatorio = aleatorio;
    }

    public Decision decidir(ResultadoRvp resultado, int intentosPrevios, Instant expedidoEn, Instant ahora) {
        switch (resultado) {
            case ResultadoRvp.Registrada r -> {
                return new Registrar(r.registroId(), null);
            }
            case ResultadoRvp.Duplicada d -> {
                return new Registrar(d.registroId(), "POLIZA_DUPLICADA: ya estaba registrada");
            }
            case ResultadoRvp.DatosInvalidos d -> {
                return new RevisionManual("DATOS_INVALIDOS: " + d.detalle());
            }
            case ResultadoRvp.Superposicion s -> {
                return new RevisionManual("SUPERPOSICION_VIGENCIA con " + s.numeroPolizaExistente()
                        + " de " + s.codigoAseguradoraExistente() + " hasta " + s.finVigenciaExistente());
            }
            default -> {
                // Todo lo demás es reintentable mientras no venza el plazo
            }
        }
        if (!ahora.isBefore(expedidoEn.plus(plazo))) {
            return new RevisionManual("PLAZO_VENCIDO: " + describir(resultado));
        }
        return switch (resultado) {
            case ResultadoRvp.LimiteExcedido l -> new Reintentar(ahora.plus(conJitter(l.esperar())), false, "LIMITE_EXCEDIDO");
            case ResultadoRvp.SinCupo s -> new Reintentar(ahora.plus(conJitter(ESPERA_SIN_CUPO)), false, null);
            default -> new Reintentar(ahora.plus(backoff(intentosPrevios)), true, describir(resultado));
        };
    }

    /** base * 2^intentos, con tope y jitter de ±20 % para que las reanudaciones no lleguen todas juntas. */
    Duration backoff(int intentosPrevios) {
        long base = backoffBase.toMillis() << Math.min(intentosPrevios, 20);
        return conJitter(Duration.ofMillis(Math.min(base, backoffMax.toMillis())));
    }

    private Duration conJitter(Duration d) {
        double factor = 0.8 + 0.4 * aleatorio.getAsDouble();
        return Duration.ofMillis((long) (d.toMillis() * factor));
    }

    private static String describir(ResultadoRvp r) {
        return switch (r) {
            case ResultadoRvp.NoDisponible n -> "NO_DISPONIBLE " + n.causa();
            case ResultadoRvp.NoAutorizado n -> "NO_AUTORIZADO";
            case ResultadoRvp.LimiteExcedido l -> "LIMITE_EXCEDIDO";
            case ResultadoRvp.SinCupo s -> "SIN_CUPO";
            default -> r.getClass().getSimpleName();
        };
    }
}
