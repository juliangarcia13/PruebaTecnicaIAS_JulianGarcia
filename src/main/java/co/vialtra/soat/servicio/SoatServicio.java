package co.vialtra.soat.servicio;

import co.vialtra.soat.dominio.Liquidacion;
import co.vialtra.soat.dominio.ReglasSoat;
import co.vialtra.soat.dominio.Vehiculo;
import co.vialtra.soat.persistencia.ConsecutivoRepositorio;
import co.vialtra.soat.persistencia.IdempotenciaRepositorio;
import co.vialtra.soat.persistencia.SoatRegistro;
import co.vialtra.soat.persistencia.SoatRepositorio;
import co.vialtra.soat.persistencia.VehiculoRepositorio;
import co.vialtra.soat.seguridad.CifradorDatos;
import co.vialtra.soat.tarifa.CacheTarifas;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * Cotización y expedición. Ninguna de las dos llama al RVP: la cotización solo usa datos locales y la
 * expedición deja el SOAT en estado de registro PENDIENTE para que {@code RegistradorRvp} lo registre
 * de forma asíncrona respetando el límite de 4/s (ver INCIDENTE.md).
 */
@Service
public class SoatServicio {

    private static final Logger log = LoggerFactory.getLogger(SoatServicio.class);

    private final VehiculoRepositorio vehiculos;
    private final SoatRepositorio soats;
    private final IdempotenciaRepositorio idempotencia;
    private final ConsecutivoRepositorio consecutivos;
    private final CacheTarifas tarifas;
    private final CifradorDatos cifrador;
    private final Clock reloj;

    public SoatServicio(VehiculoRepositorio vehiculos, SoatRepositorio soats, IdempotenciaRepositorio idempotencia,
                        ConsecutivoRepositorio consecutivos, CacheTarifas tarifas, CifradorDatos cifrador, Clock reloj) {
        this.vehiculos = vehiculos;
        this.soats = soats;
        this.idempotencia = idempotencia;
        this.consecutivos = consecutivos;
        this.tarifas = tarifas;
        this.cifrador = cifrador;
        this.reloj = reloj;
    }

    /** GET /vehiculos/{placa}/cotizacion-soat: mismas reglas que la expedición, sin escribir nada. */
    @Transactional(readOnly = true)
    public Liquidacion cotizar(String placa, Optional<LocalDate> fechaInicio) {
        Vehiculo vehiculo = vehiculos.buscar(placa).orElseThrow(Excepciones.PlacaNoEncontrada::new);
        LocalDate hoy = LocalDate.now(reloj);
        return ReglasSoat.liquidar(vehiculo, soats.finVigenciaMasReciente(placa), tarifas.todas(), hoy, fechaInicio);
    }

    /**
     * POST /soat. Una sola transacción: reserva de la Idempotency-Key, bloqueo de la placa, liquidación,
     * consecutivo e inserción del SOAT (que a la vez es la entrada de la cola de registro en el RVP).
     */
    @Transactional
    public SoatRegistro expedir(String canal, UUID claveIdempotencia, SolicitudExpedicion solicitud) {
        String hash = cifrador.hmac(solicitud.canonica());
        String id = UUID.randomUUID().toString();

        Optional<IdempotenciaRepositorio.Previa> previa = idempotencia.reservar(canal, claveIdempotencia, hash, id);
        if (previa.isPresent()) {
            if (!previa.get().hashSolicitud().equals(hash)) {
                throw new Excepciones.ConflictoIdempotencia();
            }
            log.info("soat.expedicion.repetida canal={} idemKey={} id={}", canal, claveIdempotencia, previa.get().soatId());
            return soats.buscarPorId(previa.get().soatId()).orElseThrow();
        }

        Vehiculo vehiculo = vehiculos.bloquear(solicitud.placa()).orElseThrow(Excepciones.PlacaNoEncontrada::new);
        LocalDate hoy = LocalDate.now(reloj);
        Liquidacion liq = ReglasSoat.liquidar(vehiculo, soats.finVigenciaMasReciente(solicitud.placa()),
                tarifas.todas(), hoy, Optional.ofNullable(solicitud.fechaInicio()));

        String numero = liq.expedible() ? consecutivos.siguienteNumero(hoy.getYear()) : null;
        SoatRegistro soat = new SoatRegistro(
                id, numero, solicitud.placa(), solicitud.tipoDocumento(),
                cifrador.cifrar(solicitud.documento()), solicitud.nombre(),
                cifrador.cifrar(solicitud.celular()), solicitud.correo(),
                hoy, liq.inicioVigencia(), liq.finVigencia(), liq.anioTarifa(),
                liq.prima(), liq.contribucion(), liq.tasaRegistro(), liq.total(),
                liq.estado(), liq.motivoRechazo() == null ? null : liq.motivoRechazo().name(),
                liq.expedible() ? "PENDIENTE" : "NO_APLICA",
                null, 0, null, canal, reloj.instant());
        soats.insertar(soat);

        // Solo identificadores no sensibles en el log (placa y número son públicos en el RVP)
        log.info("soat.expedicion canal={} idemKey={} id={} placa={} numero={} estado={} motivo={}",
                canal, claveIdempotencia, id, solicitud.placa(), numero, soat.estado(), soat.motivoRechazo());
        return soat;
    }

    @Transactional(readOnly = true)
    public SoatRegistro consultar(String numero) {
        return soats.buscarPorNumero(numero).orElseThrow(Excepciones.SoatNoEncontrado::new);
    }

    public String documentoEnmascarado(SoatRegistro soat) {
        return CifradorDatos.enmascarar(cifrador.descifrar(soat.documentoCifrado()));
    }
}
