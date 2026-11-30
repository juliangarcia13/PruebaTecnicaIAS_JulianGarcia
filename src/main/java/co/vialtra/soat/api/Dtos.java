package co.vialtra.soat.api;

import co.vialtra.soat.dominio.Liquidacion;
import co.vialtra.soat.persistencia.SoatRegistro;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public final class Dtos {

    private Dtos() {
    }

    public enum TipoDocumento { CC, CE, NIT, PA }

    public record TomadorDto(
            @NotNull TipoDocumento tipoDocumento,
            @NotBlank @Pattern(regexp = "^[A-Za-z0-9]{3,20}$") String documento,
            @NotBlank @Size(max = 200) String nombre,
            @NotBlank @Pattern(regexp = "^\\d{10}$") String celular,
            @NotBlank @Email @Size(max = 254) String correo) {

        @Override
        public String toString() {
            return "TomadorDto[***]"; // nunca exponer datos personales en logs o mensajes de error
        }
    }

    public record SolicitudSoatDto(
            @NotBlank @Pattern(regexp = "^[A-Za-z0-9]{5,6}$") String placa,
            LocalDate fechaInicio,
            @NotNull @Valid TomadorDto tomador) {
    }

    /** Respuesta de POST /soat (201) y base de GET /soat/{numero}. */
    public record SoatRespuesta(
            String id,
            String numero,
            String estado,
            String motivoRechazo,
            LocalDate inicioVigencia,
            LocalDate finVigencia,
            Integer anioTarifa,
            long prima,
            long contribucion,
            long tasaRegistro,
            long total,
            String estadoRegistro) {

        static SoatRespuesta de(SoatRegistro s) {
            return new SoatRespuesta(s.id(), s.numero(), s.estado(), s.motivoRechazo(), s.inicioVigencia(),
                    s.finVigencia(), s.anioTarifa(), s.prima(), s.contribucion(), s.tasaRegistro(), s.total(),
                    s.estadoRegistro());
        }
    }

    /** GET /soat/{numero}: campos del SOAT con registroId; del tomador solo tipo y documento enmascarado. */
    public record SoatDetalleRespuesta(
            String id,
            String numero,
            String placa,
            String tipoDocumentoTomador,
            String documentoTomador,
            LocalDate fechaExpedicion,
            String estado,
            String motivoRechazo,
            LocalDate inicioVigencia,
            LocalDate finVigencia,
            Integer anioTarifa,
            long prima,
            long contribucion,
            long tasaRegistro,
            long total,
            String estadoRegistro,
            String registroId) {

        static SoatDetalleRespuesta de(SoatRegistro s, String documentoEnmascarado) {
            return new SoatDetalleRespuesta(s.id(), s.numero(), s.placa(), s.tipoDocumento(), documentoEnmascarado,
                    s.fechaExpedicion(), s.estado(), s.motivoRechazo(), s.inicioVigencia(), s.finVigencia(),
                    s.anioTarifa(), s.prima(), s.contribucion(), s.tasaRegistro(), s.total(), s.estadoRegistro(),
                    s.registroId());
        }
    }

    public record CotizacionRespuesta(
            String estado,
            String motivoRechazo,
            LocalDate inicioVigencia,
            LocalDate finVigencia,
            Integer anioTarifa,
            long prima,
            long contribucion,
            long tasaRegistro,
            long total) {

        static CotizacionRespuesta de(Liquidacion l) {
            return new CotizacionRespuesta(l.estado(), l.motivoRechazo() == null ? null : l.motivoRechazo().name(),
                    l.inicioVigencia(), l.finVigencia(), l.anioTarifa(), l.prima(), l.contribucion(),
                    l.tasaRegistro(), l.total());
        }
    }

    public record ErrorRespuesta(String codigo, String mensaje) {
    }
}
