package com.intendencia.gestion_morosidad_api.modules.seguimiento;

import com.intendencia.gestion_morosidad_api.modules.captura.CapturaDtos.Cuenta;
import com.intendencia.gestion_morosidad_api.modules.captura.CapturaDtos.EstadoCuenta;
import com.intendencia.gestion_morosidad_api.shared.enums.OrigenDatos;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDateTime;
import java.util.List;

public final class SeguimientoDtos {
    private SeguimientoDtos() {}

    /** Sugerencia del buscador de cuentas. */
    public record CuentaEncontrada(String cm, OrigenDatos origen, String numeroPadron, String tipoPadron,
            String matricula, String nombre, String documento) {}

    /** {@code capturaBaseId}: captura existente que se usa como punto de partida (opcional). */
    public record Crear(@NotBlank @Size(max = 100) String nombre,
            @NotEmpty @Size(max = 100) List<@NotNull @Valid Cuenta> cuentas, Long capturaBaseId) {}

    /** {@code version}: la que se leyó al empezar a editar; si el grupo cambió, se rechaza con 409. */
    public record Actualizar(@NotBlank @Size(max = 100) String nombre,
            @NotEmpty @Size(max = 100) List<@NotNull @Valid Cuenta> cuentas, @NotNull Integer version) {}

    public record Grupo(Long id, String nombre, LocalDateTime ultimoUso, int version, int cantidadCuentas) {}

    /** Solo las cuentas COMPARABLE entran en los totales. */
    public enum Situacion { COMPARABLE, FUERA_PERIODO, NO_DISPONIBLE, SIN_INICIO }

    /** Punto de partida: primera captura del grupo que incluye la cuenta. */
    public record Inicio(LocalDateTime fecha, EstadoCuenta estado) {}

    public record CuentaAvance(String cm, OrigenDatos origen, Situacion situacion,
            LocalDateTime desde, EstadoCuenta inicial, EstadoCuenta actual) {}

    public record Avance(Grupo grupo, List<CuentaAvance> cuentas) {}

    /** {@code omitidas}: cuentas del grupo que ya no existen y no entraron en la captura. */
    public record CapturaGuardada(Long id, String nombre, LocalDateTime fecha, int cantidadCuentas, int omitidas) {}
}
