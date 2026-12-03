package com.intendencia.gestion_morosidad_api.modules.auditoria;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

public record CambioAuditado(String accion, Object valorAnterior, Object nuevoValor) {
    public static void registrar(Object anterior, Object nuevo) {
        registrar(null, anterior, nuevo);
    }

    public static void registrar(String accion, Object anterior, Object nuevo) {
        RequestAttributes solicitud = RequestContextHolder.getRequestAttributes();
        if (solicitud != null) {
            solicitud.setAttribute(CambioAuditado.class.getName(), new CambioAuditado(accion, anterior, nuevo),
                    RequestAttributes.SCOPE_REQUEST);
        }
    }
}
