package com.intendencia.gestion_morosidad_api.modules.sincronizacion.service;

import com.intendencia.gestion_morosidad_api.modules.auditoria.CambioAuditado;
import com.intendencia.gestion_morosidad_api.shared.exception.ReglaNegocioException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Collections;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PeriodoSincronizacionService {
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public Integer anioMinimo() {
        return jdbc.queryForObject("SELECT anio_minimo FROM configuracion_sincronizacion WHERE id=1", Integer.class);
    }

    @Transactional
    public void guardar(Integer anio) {
        if (anio != null && (anio < 1900 || anio > LocalDate.now(clock).getYear())) {
            throw new ReglaNegocioException("El año mínimo debe estar entre 1900 y el año actual.");
        }
        Integer anterior = jdbc.queryForObject(
                "SELECT anio_minimo FROM configuracion_sincronizacion WHERE id=1 FOR UPDATE", Integer.class);
        jdbc.update("UPDATE configuracion_sincronizacion SET anio_minimo=? WHERE id=1", anio);
        CambioAuditado.registrar(Collections.singletonMap("anioMinimo", anterior),
                Collections.singletonMap("anioMinimo", anio));
    }
}
