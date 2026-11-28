package com.intendencia.gestion_morosidad_api.modules.reporte;

import com.intendencia.gestion_morosidad_api.modules.gestion.ResultadoGestion;

public record ConteoGestion(long accionId, String accionNombre, ResultadoGestion respuesta, long cantidad) {}
