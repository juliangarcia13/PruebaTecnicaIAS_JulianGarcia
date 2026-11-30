package co.vialtra.soat.dominio;

/** Aritmética de montos en pesos enteros (long), sin punto flotante. */
public final class Montos {

    private Montos() {
    }

    /** 50 % de la prima redondeado al peso; la mitad sube. */
    public static long contribucion(long prima) {
        return (prima + 1) / 2;
    }

    /** Prima + contribución + tasa, redondeado a la centena más cercana; la mitad sube. */
    public static long total(long prima, long contribucion, long tasaRegistro) {
        long suma = prima + contribucion + tasaRegistro;
        return ((suma + 50) / 100) * 100;
    }
}
