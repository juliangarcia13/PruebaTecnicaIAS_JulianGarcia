package co.vialtra.soat.seguridad;

import co.vialtra.soat.config.SoatPropiedades;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Cifrado a nivel de aplicación de los datos sensibles (Ley 1581): documento y celular.
 * AES-256-GCM con IV aleatorio de 12 bytes. Formato: "v1." + Base64(iv || texto cifrado + tag).
 * El prefijo de versión permite rotar la clave sin migrar todo de una vez.
 */
@Component
public class CifradorDatos {

    private static final String VERSION = "v1.";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec claveAes;
    private final SecretKeySpec claveHmac;
    private final SecureRandom aleatorio = new SecureRandom();

    public CifradorDatos(SoatPropiedades propiedades) {
        byte[] aes = Base64.getDecoder().decode(propiedades.claveCifrado());
        if (aes.length != 32) {
            throw new IllegalStateException("SOAT_CLAVE_CIFRADO debe ser de 32 bytes en Base64");
        }
        byte[] hmac = Base64.getDecoder().decode(propiedades.claveHmac());
        if (hmac.length < 32) {
            throw new IllegalStateException("SOAT_CLAVE_HMAC debe tener al menos 32 bytes en Base64");
        }
        this.claveAes = new SecretKeySpec(aes, "AES");
        this.claveHmac = new SecretKeySpec(hmac, "HmacSHA256");
    }

    public String cifrar(String textoPlano) {
        if (textoPlano == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            aleatorio.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, claveAes, new GCMParameterSpec(TAG_BITS, iv));
            byte[] cifrado = cipher.doFinal(textoPlano.getBytes(StandardCharsets.UTF_8));
            byte[] salida = ByteBuffer.allocate(iv.length + cifrado.length).put(iv).put(cifrado).array();
            return VERSION + Base64.getEncoder().encodeToString(salida);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No fue posible cifrar", e);
        }
    }

    public String descifrar(String valorCifrado) {
        if (valorCifrado == null) {
            return null;
        }
        if (!valorCifrado.startsWith(VERSION)) {
            throw new IllegalStateException("Versión de cifrado no soportada");
        }
        try {
            byte[] datos = Base64.getDecoder().decode(valorCifrado.substring(VERSION.length()));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, claveAes, new GCMParameterSpec(TAG_BITS, datos, 0, IV_BYTES));
            byte[] plano = cipher.doFinal(datos, IV_BYTES, datos.length - IV_BYTES);
            return new String(plano, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No fue posible descifrar", e);
        }
    }

    /** HMAC-SHA256 en hexadecimal: huella no reversible sin la clave (un SHA-256 simple de una cédula sí lo es). */
    public String hmac(String texto) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(claveHmac);
            return HexFormat.of().formatHex(mac.doFinal(texto.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No fue posible calcular el HMAC", e);
        }
    }

    /** Para respuestas: deja visibles solo los 4 últimos caracteres. */
    public static String enmascarar(String valor) {
        if (valor == null) {
            return null;
        }
        int visibles = Math.min(4, valor.length());
        return "*".repeat(valor.length() - visibles) + valor.substring(valor.length() - visibles);
    }
}
