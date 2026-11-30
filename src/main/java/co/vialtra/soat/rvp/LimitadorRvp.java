package co.vialtra.soat.rvp;

/** Cuota global de llamadas al RVP. Cada llamada (token, consulta, registro, anulación) pide un permiso. */
public interface LimitadorRvp {

    /** @return true si se concedió el permiso; nunca bloquea. */
    boolean intentarAdquirir();
}
