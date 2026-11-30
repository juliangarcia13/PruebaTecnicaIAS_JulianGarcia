package co.vialtra.soat.rvp;

import java.time.Duration;

/** Resultado de un intento de registro en el RVP, ya clasificado. */
public sealed interface ResultadoRvp {

    /** 201 REGISTRADA. */
    record Registrada(String registroId) implements ResultadoRvp {
    }

    /** 409 POLIZA_DUPLICADA: el número ya estaba registrado (p. ej. un 503 o un timeout previo que sí registró). */
    record Duplicada(String registroId) implements ResultadoRvp {
    }

    /** 422 SUPERPOSICION_VIGENCIA: la placa tiene otro SOAT (de cualquier aseguradora) que se cruza. */
    record Superposicion(String numeroPolizaExistente, String codigoAseguradoraExistente,
                         String finVigenciaExistente) implements ResultadoRvp {
    }

    /** 422 DATOS_INVALIDOS. */
    record DatosInvalidos(String detalle) implements ResultadoRvp {
    }

    /** 429 LIMITE_EXCEDIDO: el RVP rechazó sin procesar. */
    record LimiteExcedido(Duration esperar) implements ResultadoRvp {
    }

    /** 503, 5xx, timeout o error de red: resultado INCIERTO (pudo haber quedado registrado). */
    record NoDisponible(String causa) implements ResultadoRvp {
    }

    /** 401: el token venció o fue revocado; se descarta y se pide otro en el siguiente intento. */
    record NoAutorizado() implements ResultadoRvp {
    }

    /** El limitador local no concedió permiso: no se llamó al RVP. */
    record SinCupo() implements ResultadoRvp {
    }
}
