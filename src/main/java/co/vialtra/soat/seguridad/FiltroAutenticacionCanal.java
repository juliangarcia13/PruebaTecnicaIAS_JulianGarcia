package co.vialtra.soat.seguridad;

import co.vialtra.soat.config.SoatPropiedades;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Exige "Authorization: Bearer <token de servicio del canal>" en los endpoints de negocio.
 * Los tokens vienen de la variable de entorno SOAT_TOKENS_CANAL; en memoria solo se guarda su SHA-256
 * y la comparación es de tiempo constante. El canal autenticado queda como atributo de la solicitud
 * (se usa para separar las claves de idempotencia y para auditoría).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class FiltroAutenticacionCanal extends OncePerRequestFilter {

    public static final String ATRIBUTO_CANAL = "soat.canal";

    private final Map<String, byte[]> hashPorCanal = new LinkedHashMap<>();

    public FiltroAutenticacionCanal(SoatPropiedades propiedades) {
        for (String par : propiedades.tokensCanal().split(",")) {
            String[] partes = par.trim().split("=", 2);
            if (partes.length != 2 || partes[1].length() < 16) {
                throw new IllegalStateException("SOAT_TOKENS_CANAL inválido: use canal=token (token de 16+ caracteres)");
            }
            hashPorCanal.put(partes[0], sha256(partes[1]));
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String ruta = request.getRequestURI();
        return !(ruta.startsWith("/soat") || ruta.startsWith("/vehiculos"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String canal = canalDe(request.getHeader("Authorization"));
        if (canal == null) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setHeader("WWW-Authenticate", "Bearer");
            response.getWriter().write("{\"codigo\":\"NO_AUTORIZADO\",\"mensaje\":\"Token de canal ausente o inválido\"}");
            return;
        }
        request.setAttribute(ATRIBUTO_CANAL, canal);
        chain.doFilter(request, response);
    }

    private String canalDe(String autorizacion) {
        if (autorizacion == null || !autorizacion.startsWith("Bearer ")) {
            return null;
        }
        byte[] presentado = sha256(autorizacion.substring("Bearer ".length()).trim());
        String encontrado = null;
        for (Map.Entry<String, byte[]> e : hashPorCanal.entrySet()) {
            if (MessageDigest.isEqual(e.getValue(), presentado)) {
                encontrado = e.getKey();
            }
        }
        return encontrado;
    }

    private static byte[] sha256(String valor) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(valor.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
