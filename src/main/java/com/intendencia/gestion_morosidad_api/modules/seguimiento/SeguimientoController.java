package com.intendencia.gestion_morosidad_api.modules.seguimiento;

import static com.intendencia.gestion_morosidad_api.modules.seguimiento.SeguimientoDtos.*;

import com.intendencia.gestion_morosidad_api.modules.auditoria.CambioAuditado;
import com.intendencia.gestion_morosidad_api.shared.enums.OrigenDatos;
import jakarta.validation.Valid;
import java.net.URI;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Los grupos son privados: el dueño sale siempre de la sesión, también para ADMINISTRADOR. */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMINISTRADOR','NOTIFICADOR','ANALISTA')")
public class SeguimientoController {
    private final SeguimientoService service;

    /** Sugerencias por CM, padrón, matrícula, documento o nombre, con o sin deuda (hasta 10). */
    @GetMapping("/cuentas")
    public List<CuentaEncontrada> buscarCuentas(@RequestParam String buscar,
            @RequestParam(required = false) OrigenDatos origen) {
        return service.buscarCuentas(buscar, origen);
    }

    @GetMapping("/grupos-seguimiento")
    public List<Grupo> listar(Principal usuario) {
        return service.listar(usuario.getName());
    }

    @PostMapping("/grupos-seguimiento")
    public ResponseEntity<Grupo> crear(@Valid @RequestBody Crear peticion, Principal usuario) {
        var grupo = service.crear(peticion, usuario.getName());
        return ResponseEntity.created(URI.create("/api/grupos-seguimiento/" + grupo.id())).body(grupo);
    }

    @PutMapping("/grupos-seguimiento/{id}")
    public Grupo actualizar(@PathVariable Long id, @Valid @RequestBody Actualizar peticion, Principal usuario) {
        return service.actualizar(id, peticion, usuario.getName());
    }

    @DeleteMapping("/grupos-seguimiento/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(@PathVariable Long id, Principal usuario) {
        service.eliminar(id, usuario.getName());
    }

    @GetMapping("/grupos-seguimiento/{id}/avance")
    public Avance avance(@PathVariable Long id, Principal usuario) {
        return service.avance(id, usuario.getName());
    }

    @PutMapping("/grupos-seguimiento/{id}/ultimo-uso")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void registrarUso(@PathVariable Long id, Principal usuario) {
        service.registrarUso(id, usuario.getName());
    }

    @PostMapping("/grupos-seguimiento/{id}/capturas")
    @ResponseStatus(HttpStatus.CREATED)
    public CapturaGuardada guardarCaptura(@PathVariable Long id, Principal usuario) {
        var captura = service.guardarCaptura(id, usuario.getName());
        if (captura != null && captura.id() != null) {
            CambioAuditado.registrar(null, Map.of("capturaId", captura.id()));
        }
        return captura;
    }
}
