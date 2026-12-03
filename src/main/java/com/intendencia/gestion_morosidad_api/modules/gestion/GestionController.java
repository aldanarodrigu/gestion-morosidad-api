package com.intendencia.gestion_morosidad_api.modules.gestion;

import java.security.Principal;
import com.intendencia.gestion_morosidad_api.modules.accion.dto.AccionResponse;
import com.intendencia.gestion_morosidad_api.modules.auditoria.CambioAuditado;
import com.intendencia.gestion_morosidad_api.modules.gestion.dto.GestionRequest;
import com.intendencia.gestion_morosidad_api.modules.gestion.dto.GestionResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/gestiones")
@PreAuthorize("hasAnyRole('ADMINISTRADOR', 'NOTIFICADOR', 'ANALISTA')")
public class GestionController {

    private final GestionService gestionService;

    public GestionController(GestionService gestionService) {
        this.gestionService = gestionService;
    }

    @GetMapping
    public ResponseEntity<List<GestionResponse>> getAll() {
        return ResponseEntity.ok(
                gestionService.getAllGestiones()
        );
    }

    @GetMapping("/deuda/{deudaId}")
    public List<GestionResponse> listarPorDeuda(@PathVariable Long deudaId) {
        return gestionService.listarPorDeuda(deudaId);
    }

    @GetMapping("/{id}")
    public ResponseEntity<GestionResponse> getById(
            @PathVariable Long id
    ) {
        return ResponseEntity.ok(
                gestionService.getGestionById(id)
        );
    }

    @GetMapping("/deuda/{deudaId}/acciones-disponibles")
    public ResponseEntity<List<AccionResponse>> getAccionesDisponibles(
            @PathVariable Long deudaId
    ) {
        return ResponseEntity.ok(
                gestionService.getAccionesDisponibles(deudaId)
        );
    }

    @PostMapping
    @PreAuthorize("hasRole('NOTIFICADOR')")
    public ResponseEntity<GestionResponse> create(
            @Valid @RequestBody GestionRequest request, Principal principal
    ) {
        GestionResponse gestion = gestionService.createGestion(request, principal.getName());
        if (gestion != null && gestion.id() != null) {
            CambioAuditado.registrar(null, Map.of("gestionId", gestion.id(),
                    "deudaId", request.deudaId(), "accionId", request.accionId(), "resultado", request.resultado()));
        }
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(gestion);
    }
}
