package co.vialtra.soat.rvp;

import co.vialtra.soat.persistencia.SoatRegistro;
import co.vialtra.soat.persistencia.SoatRepositorio;
import co.vialtra.soat.persistencia.VehiculoRepositorio;
import co.vialtra.soat.seguridad.CifradorDatos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Worker de registro en el RVP (outbox). Corre en las 3 instancias: cada una reclama lotes pequeños con
 * FOR UPDATE SKIP LOCKED y el limitador global asegura que entre todas no superen la cuota.
 * Si una instancia se reinicia a mitad de un intento, el arriendo vence y otra lo retoma.
 */
@Component
@ConditionalOnProperty(name = "rvp.registro.habilitado", havingValue = "true")
public class RegistradorRvp {

    private static final Logger log = LoggerFactory.getLogger(RegistradorRvp.class);
    private static final Duration ARRIENDO = Duration.ofSeconds(30);

    private final SoatRepositorio soats;
    private final VehiculoRepositorio vehiculos;
    private final ClienteRvp cliente;
    private final CifradorDatos cifrador;
    private final RvpPropiedades propiedades;
    private final PoliticaRegistro politica;
    // Reloj real (UTC) para plazos y reintentos; el reloj de negocio puede estar fijo en pruebas
    private final Clock reloj = Clock.systemUTC();

    public RegistradorRvp(SoatRepositorio soats, VehiculoRepositorio vehiculos, ClienteRvp cliente,
                          CifradorDatos cifrador, RvpPropiedades propiedades) {
        this.soats = soats;
        this.vehiculos = vehiculos;
        this.cliente = cliente;
        this.cifrador = cifrador;
        this.propiedades = propiedades;
        var r = propiedades.registro();
        this.politica = new PoliticaRegistro(r.plazo(), r.backoffBase(), r.backoffMax(),
                () -> ThreadLocalRandom.current().nextDouble());
    }

    @Scheduled(fixedDelayString = "${rvp.registro.intervalo-ms}")
    public void procesarPendientes() {
        for (SoatRegistro soat : soats.reclamarPendientes(propiedades.registro().lote(), ARRIENDO)) {
            try {
                procesar(soat);
            } catch (RuntimeException e) {
                // El arriendo vencerá y se reintentará; nunca se registra el contenido de la solicitud
                log.error("rvp.registro.error_inesperado numero={} tipo={}", soat.numero(), e.getClass().getSimpleName());
            }
        }
    }

    void procesar(SoatRegistro soat) {
        String clase = vehiculos.buscar(soat.placa()).orElseThrow().clase().name();
        SolicitudRegistroRvp solicitud = new SolicitudRegistroRvp(
                propiedades.codigoAseguradora(), soat.numero(), soat.placa(), clase,
                soat.inicioVigencia(), soat.finVigencia(), soat.tipoDocumento(),
                cifrador.descifrar(soat.documentoCifrado()), soat.prima());

        ResultadoRvp resultado = cliente.registrar(solicitud);
        PoliticaRegistro.Decision decision = politica.decidir(resultado, soat.registroIntentos(), soat.creadoEn(),
                reloj.instant());

        switch (decision) {
            case PoliticaRegistro.Registrar r -> {
                soats.marcarRegistrado(soat.id(), r.registroId(), r.detalle());
                log.info("rvp.registro.ok numero={} registroId={} intentos={}", soat.numero(), r.registroId(),
                        soat.registroIntentos() + 1);
            }
            case PoliticaRegistro.RevisionManual m -> {
                soats.marcarRevisionManual(soat.id(), m.detalle());
                // Alerta operativa: el SOAT no es visible para las autoridades hasta que alguien lo resuelva
                log.warn("rvp.registro.revision_manual numero={} placa={} detalle={}", soat.numero(), soat.placa(),
                        m.detalle());
            }
            case PoliticaRegistro.Reintentar r -> {
                soats.reprogramar(soat.id(), r.cuando(), r.contarIntento(), r.detalle());
                if (r.contarIntento()) {
                    log.warn("rvp.registro.reintento numero={} intento={} detalle={}", soat.numero(),
                            soat.registroIntentos() + 1, r.detalle());
                }
            }
        }
    }
}
