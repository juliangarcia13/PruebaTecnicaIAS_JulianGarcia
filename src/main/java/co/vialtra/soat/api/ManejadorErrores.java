package co.vialtra.soat.api;

import co.vialtra.soat.api.Dtos.ErrorRespuesta;
import co.vialtra.soat.servicio.Excepciones;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

/**
 * Traduce errores a respuestas sin eco de los valores recibidos: un 400 nunca devuelve ni registra el
 * documento o el celular que venían en el cuerpo, solo el nombre del campo inválido.
 */
@RestControllerAdvice
public class ManejadorErrores {

    private static final Logger log = LoggerFactory.getLogger(ManejadorErrores.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorRespuesta> invalido(MethodArgumentNotValidException e) {
        String campos = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField())
                .distinct().sorted()
                .collect(Collectors.joining(", "));
        return error(HttpStatus.BAD_REQUEST, "SOLICITUD_INVALIDA", "Campos inválidos: " + campos);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ErrorRespuesta> ilegible(Exception e) {
        return error(HttpStatus.BAD_REQUEST, "SOLICITUD_INVALIDA", "Cuerpo o parámetros con formato inválido");
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    ResponseEntity<ErrorRespuesta> sinEncabezado(MissingRequestHeaderException e) {
        return error(HttpStatus.BAD_REQUEST, "SOLICITUD_INVALIDA", "Falta el encabezado " + e.getHeaderName());
    }

    @ExceptionHandler(Excepciones.PlacaNoEncontrada.class)
    ResponseEntity<ErrorRespuesta> placa(Excepciones.PlacaNoEncontrada e) {
        return error(HttpStatus.NOT_FOUND, "PLACA_NO_ENCONTRADA", e.getMessage());
    }

    @ExceptionHandler(Excepciones.SoatNoEncontrado.class)
    ResponseEntity<ErrorRespuesta> soat(Excepciones.SoatNoEncontrado e) {
        return error(HttpStatus.NOT_FOUND, "SOAT_NO_ENCONTRADO", e.getMessage());
    }

    @ExceptionHandler(Excepciones.ConflictoIdempotencia.class)
    ResponseEntity<ErrorRespuesta> idempotencia(Excepciones.ConflictoIdempotencia e) {
        return error(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUTILIZADA", e.getMessage());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ErrorRespuesta> sinRuta(NoResourceFoundException e) {
        return error(HttpStatus.NOT_FOUND, "RECURSO_NO_ENCONTRADO", "Ruta no encontrada");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorRespuesta> metodo(HttpRequestMethodNotSupportedException e) {
        return error(HttpStatus.METHOD_NOT_ALLOWED, "METODO_NO_PERMITIDO", "Método no permitido");
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorRespuesta> inesperado(Exception e) {
        // Solo el tipo: el mensaje de algunas excepciones (p. ej. de SQL) podría contener parámetros
        log.error("error.inesperado tipo={}", e.getClass().getName());
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "ERROR_INTERNO", "Error interno");
    }

    private static ResponseEntity<ErrorRespuesta> error(HttpStatus status, String codigo, String mensaje) {
        return ResponseEntity.status(status).body(new ErrorRespuesta(codigo, mensaje));
    }
}
