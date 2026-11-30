package co.vialtra.soat.api;

import co.vialtra.soat.api.Dtos.CotizacionRespuesta;
import co.vialtra.soat.api.Dtos.SoatDetalleRespuesta;
import co.vialtra.soat.api.Dtos.SoatRespuesta;
import co.vialtra.soat.api.Dtos.SolicitudSoatDto;
import co.vialtra.soat.persistencia.SoatRegistro;
import co.vialtra.soat.seguridad.FiltroAutenticacionCanal;
import co.vialtra.soat.servicio.SoatServicio;
import co.vialtra.soat.servicio.SolicitudExpedicion;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@RestController
public class SoatControlador {

    private final SoatServicio servicio;

    public SoatControlador(SoatServicio servicio) {
        this.servicio = servicio;
    }

    @PostMapping("/soat")
    public ResponseEntity<SoatRespuesta> expedir(
            @RequestAttribute(FiltroAutenticacionCanal.ATRIBUTO_CANAL) String canal,
            @RequestHeader("Idempotency-Key") UUID claveIdempotencia,
            @Valid @RequestBody SolicitudSoatDto cuerpo) {
        var t = cuerpo.tomador();
        SolicitudExpedicion solicitud = new SolicitudExpedicion(
                normalizarPlaca(cuerpo.placa()), cuerpo.fechaInicio(), t.tipoDocumento().name(),
                t.documento(), t.nombre().trim(), t.celular(), t.correo().trim().toLowerCase(Locale.ROOT));
        SoatRegistro soat = servicio.expedir(canal, claveIdempotencia, solicitud);
        // 201 también en la repetición idempotente: el canal recibe exactamente el mismo resultado
        return ResponseEntity.status(HttpStatus.CREATED).body(SoatRespuesta.de(soat));
    }

    @GetMapping("/soat/{numero}")
    public SoatDetalleRespuesta consultar(@PathVariable String numero) {
        SoatRegistro soat = servicio.consultar(numero.toUpperCase(Locale.ROOT));
        return SoatDetalleRespuesta.de(soat, servicio.documentoEnmascarado(soat));
    }

    @GetMapping("/vehiculos/{placa}/cotizacion-soat")
    public CotizacionRespuesta cotizar(
            @PathVariable String placa,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fechaInicio) {
        return CotizacionRespuesta.de(servicio.cotizar(normalizarPlaca(placa), Optional.ofNullable(fechaInicio)));
    }

    private static String normalizarPlaca(String placa) {
        return placa.trim().toUpperCase(Locale.ROOT);
    }
}
