package com.intendencia.gestion_morosidad_api.modules.auditoria;

import com.intendencia.gestion_morosidad_api.modules.auth.TokenService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import tools.jackson.databind.json.JsonMapper;

/** Registra operaciones exitosas en la API después de resolver la ruta y el resultado HTTP. */
@RequiredArgsConstructor
@Slf4j
public class AuditoriaHttpFilter extends OncePerRequestFilter {
    private static final String USUARIO_INGRESO = AuditoriaHttpFilter.class.getName() + ".usuarioIngreso";
    private static final String INICIO_SESION = "INICIO_SESION";
    private static final Set<String> CONSULTAS = Set.of(
            "/api/deudas", "/api/contribuyentes", "/api/padrones", "/api/cancelaciones",
            "/api/convenios", "/api/gestiones", "/api/reportes", "/api/capturas-cartera",
            "/api/cuentas", "/api/grupos-seguimiento", "/api/usuarios");
    private static final Set<String> CAMBIOS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> CONSULTAS_CATALOGO = Set.of(
            "/api/deudas/tipos-padron", "/api/cancelaciones/motivos",
            "/api/gestiones/deuda/{deudaId}/acciones-disponibles");
    private static final Set<String> CLAVES_RECURSO = Set.of(
            "id", "deudaId", "contribuyenteId", "cm", "numeroPadron", "numPadron", "tipoPadron");
    private static final List<String> FILTROS = List.of(
            "origen", "estado", "segmento", "tipoPadron", "desde", "hasta",
            "agrupar", "conContacto", "page", "size", "pagina", "tamanio", "vencida",
            "incluirConvenios", "sort", "tributo");
    private static final List<String> FILTROS_CON_DATOS = List.of(
            "buscar", "busqueda", "contribuyente", "nombre", "documento", "matricula",
            "padron", "cm", "localidad", "motivo");
    private static final Pattern VALOR_CORTO = Pattern.compile("[\\p{L}\\p{N}._, -]{1,100}");

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public static void identificarIngreso(HttpServletRequest request, Long usuarioId) {
        request.setAttribute(USUARIO_INGRESO, usuarioId);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        chain.doFilter(request, response);
        int estado = response.getStatus();
        if (estado < 200 || estado >= 300) return;

        var patron = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (patron == null) return;
        String ruta = patron.toString();
        String metodo = request.getMethod();
        String formato = formatoPlanilla(response.getContentType());
        String tipo = tipo(metodo, ruta, formato);
        if (tipo == null) return;
        Long usuario = usuario(request, tipo);
        if (usuario == null) return;

        try {
            var cambio = request.getAttribute(CambioAuditado.class.getName()) instanceof CambioAuditado valores
                    ? valores : new CambioAuditado(null, null, null);
            String nombreAccion = cambio.accion() == null ? tipo : cambio.accion();
            String accion = nombreAccion + " " + metodo + " " + ruta + " HTTP " + estado;
            if (formato != null) accion += " formato=" + formato;
            var recurso = recurso(request);
            var filtros = "GET".equals(metodo) || formato != null || "SOLICITAR_SINCRONIZACION".equals(tipo)
                    ? filtros(request) : Map.of();
            if (!recurso.isEmpty()) accion += " recurso=" + json.writeValueAsString(recurso);
            if (!filtros.isEmpty()) accion += " filtros=" + json.writeValueAsString(filtros);

            jdbc.update("""
                    INSERT INTO auditorias (usuario_id, accion, valor_anterior, nuevo_valor)
                    VALUES (?, ?, CAST(? AS jsonb), CAST(? AS jsonb))
                    """, usuario, accion, serializarValor(cambio.valorAnterior()), serializarValor(cambio.nuevoValor()));
        } catch (RuntimeException ex) {
            // La operación ya respondió. Evita inducir reintentos de un cambio que pudo confirmarse.
            log.error("No se pudo guardar auditoría de {} {} para el usuario {} ({})",
                    metodo, ruta, usuario, ex.getClass().getSimpleName());
        }
    }

    private String serializarValor(Object valor) {
        return valor == null ? null : json.writeValueAsString(valor);
    }

    private static String tipo(String metodo, String ruta, String formato) {
        if (!ruta.startsWith("/api/")) return null;
        if (formato != null) {
            return switch (ruta) {
                case "/api/deudas/exportar" -> "EXPORTAR_CARTERA";
                case "/api/cancelaciones/exportar" -> "EXPORTAR_CANCELACIONES";
                case "/api/reportes/cartera/exportar" -> "EXPORTAR_REPORTE_CARTERA";
                default -> "EXPORTAR_PLANILLA";
            };
        }
        if (CAMBIOS.contains(metodo)) return tipoCambio(metodo, ruta);
        if (!"GET".equals(metodo)) return null;
        if (CONSULTAS_CATALOGO.contains(ruta)) return null;
        return CONSULTAS.stream().anyMatch(base -> ruta.equals(base) || ruta.startsWith(base + "/"))
                ? "CONSULTA" : null;
    }

    private static String tipoCambio(String metodo, String ruta) {
        return switch (metodo + " " + ruta) {
            case "POST /api/auth/login" -> INICIO_SESION;
            case "POST /api/auth/logout" -> "CIERRE_SESION";
            case "POST /api/gestiones" -> "REGISTRAR_GESTION";
            case "POST /api/capturas-cartera" -> "CAPTURAR_CARTERA";
            case "POST /api/grupos-seguimiento/{id}/capturas" -> "CAPTURAR_GRUPO_SEGUIMIENTO";
            case "POST /api/usuarios" -> "CREAR_USUARIO";
            case "PUT /api/usuarios/{id}" -> "ACTUALIZAR_USUARIO";
            case "POST /api/usuarios/{id}/password/reset" -> "RESTABLECER_CONTRASENA";
            case "PUT /api/auth/me/password" -> "CAMBIAR_CONTRASENA";
            case "POST /api/segmentos-mora" -> "CREAR_SEGMENTO_MORA";
            case "POST /api/configuraciones-segmento" -> "CONFIGURAR_RANGO_MORA";
            case "PUT /api/configuraciones-segmento" -> "CONFIGURAR_PERIODOS_MORA";
            case "DELETE /api/configuraciones-segmento/tipo-padron/{tipoPadron}" -> "RESTAURAR_PERIODOS_MORA";
            case "PUT /api/sincronizaciones/configuracion" -> "CONFIGURAR_PERIODO_SINCRONIZACION";
            case "POST /api/sincronizaciones/deudas", "POST /api/sincronizaciones/ejecucion" -> "SOLICITAR_SINCRONIZACION";
            case "POST /api/sincronizaciones/ejecucion/cancelar" -> "SOLICITAR_CANCELACION_SINCRONIZACION";
            case "POST /api/acciones" -> "CREAR_ACCION_GESTION";
            case "PUT /api/acciones/{id}" -> "CAMBIAR_ESTADO_ACCION_GESTION";
            case "PUT /api/acciones/{id}/datos" -> "EDITAR_ACCION_GESTION";
            case "DELETE /api/acciones/{id}" -> "ELIMINAR_ACCION_GESTION";
            case "POST /api/tributos" -> "CREAR_TRIBUTO";
            case "PUT /api/tributos/{id}" -> "EDITAR_TRIBUTO";
            case "DELETE /api/tributos/{id}" -> "ELIMINAR_TRIBUTO";
            case "PUT /api/deudas/{id}/estado" -> "CAMBIAR_ESTADO_DEUDA";
            case "PUT /api/contribuyentes/{cm}/contactos" -> "ACTUALIZAR_CONTACTO";
            case "POST /api/grupos-seguimiento" -> "CREAR_GRUPO_SEGUIMIENTO";
            case "PUT /api/grupos-seguimiento/{id}" -> "EDITAR_GRUPO_SEGUIMIENTO";
            case "DELETE /api/grupos-seguimiento/{id}" -> "ELIMINAR_GRUPO_SEGUIMIENTO";
            case "PUT /api/grupos-seguimiento/{id}/ultimo-uso" -> null;
            default -> "CAMBIO";
        };
    }

    private static String formatoPlanilla(String contentType) {
        if (contentType == null) return null;
        return switch (contentType.split(";", 2)[0]) {
            case "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "XLSX";
            case "text/csv" -> "CSV";
            default -> null;
        };
    }

    private static Long usuario(HttpServletRequest request, String tipo) {
        if (INICIO_SESION.equals(tipo)) {
            return request.getAttribute(USUARIO_INGRESO) instanceof Long id ? id : null;
        }
        if (request.getUserPrincipal() instanceof JwtAuthenticationToken jwt && jwt.isAuthenticated()
                && jwt.getToken().getClaims().get(TokenService.CLAIM_USUARIO_ID) instanceof Number id) {
            return id.longValue();
        }
        return null;
    }

    private static Map<String, String> recurso(HttpServletRequest request) {
        Map<String, String> valores = new LinkedHashMap<>();
        if (request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> variables) {
            for (String clave : CLAVES_RECURSO) {
                if (variables.get(clave) instanceof String valor && VALOR_CORTO.matcher(valor).matches()) {
                    valores.put(clave, valor);
                }
            }
        }
        return valores;
    }

    private static Map<String, String> filtros(HttpServletRequest request) {
        Map<String, String> valores = new LinkedHashMap<>();
        for (String filtro : FILTROS) {
            String valor = request.getParameter(filtro);
            if (valor != null && !valor.isBlank()) {
                valores.put(filtro, VALOR_CORTO.matcher(valor).matches() ? valor : "[aplicado]");
            }
        }
        for (String filtro : FILTROS_CON_DATOS) {
            String valor = request.getParameter(filtro);
            if (valor != null && !valor.isBlank()) valores.put(filtro, "[aplicado]");
        }
        return valores;
    }
}
