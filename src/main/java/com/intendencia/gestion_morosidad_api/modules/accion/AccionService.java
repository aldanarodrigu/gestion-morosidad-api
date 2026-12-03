package com.intendencia.gestion_morosidad_api.modules.accion;

import com.intendencia.gestion_morosidad_api.modules.accion.dto.AccionRequest;
import com.intendencia.gestion_morosidad_api.modules.accion.dto.AccionResponse;
import com.intendencia.gestion_morosidad_api.modules.accion.dto.AccionUpdateRequest;
import com.intendencia.gestion_morosidad_api.modules.auditoria.CambioAuditado;
import com.intendencia.gestion_morosidad_api.shared.exception.RecursoNoEncontradoException;
import com.intendencia.gestion_morosidad_api.shared.exception.RecursoYaExisteException;
import com.intendencia.gestion_morosidad_api.shared.exception.ReglaNegocioException;
import com.intendencia.gestion_morosidad_api.modules.gestion.GestionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import com.intendencia.gestion_morosidad_api.modules.accion_segmento.AccionSegmento;
import com.intendencia.gestion_morosidad_api.modules.accion_segmento.AccionSegmentoRepository;
import com.intendencia.gestion_morosidad_api.modules.segmento.repository.SegmentoMoraRepository;
import com.intendencia.gestion_morosidad_api.modules.segmento.dto.SegmentoMoraResponse;
import com.intendencia.gestion_morosidad_api.modules.segmento.entity.SegmentoMora;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AccionService {

    private final AccionRepository accionRepository;

    private final AccionSegmentoRepository accionSegmentoRepository;
    private final SegmentoMoraRepository segmentoMoraRepository;
    private final GestionRepository gestionRepository;

    public List<AccionResponse> getAllAcciones() {
        var porAccion = accionSegmentoRepository.findAllByOrderByIdAsc().stream()
                .collect(Collectors.groupingBy(v -> v.getAccion().getId(),
                        Collectors.mapping(v -> SegmentoMoraResponse.de(v.getSegmentoMora()), Collectors.toList())));
        return accionRepository.findAll().stream()
                .map(a -> new AccionResponse(a.getId(), a.getNombre(), a.getActivo(),
                        porAccion.getOrDefault(a.getId(), List.of())))
                .toList();
    }

    public AccionResponse getAccionById(Long id) {

        Accion accion = accionRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException(
                        "No se encontró la acción con id: " + id
                ));

        return mapToResponse(accion);
    }

    @Transactional
    public AccionResponse createAccion(AccionRequest request) {

        var segmento = buscarSegmento(request.segmentoId());
        String nombre = request.nombre().trim();
        if (accionRepository.existsByNombreIgnoreCase(nombre)) {
            throw new RecursoYaExisteException(
                    "Ya existe una acción con el nombre: " + request.nombre()
            );
        }

        Accion accion = new Accion();
        accion.setNombre(nombre);
        accion.setActivo(true);

        Accion accionGuardada = accionRepository.save(accion);
        vincular(accionGuardada, segmento);
        return new AccionResponse(accionGuardada.getId(), accionGuardada.getNombre(),
                accionGuardada.getActivo(), List.of(SegmentoMoraResponse.de(segmento)));
    }

    @Transactional
    public AccionResponse updateEstado(
            Long id,
            AccionUpdateRequest request) {

        Accion accion = buscarParaModificar(id);

        boolean activoAnterior = accion.getActivo();
        accion.setActivo(request.activo());

        Accion guardada = accionRepository.save(accion);
        CambioAuditado.registrar(Map.of("activo", activoAnterior), Map.of("activo", guardada.getActivo()));
        return mapToResponse(guardada);
    }

    @Transactional
    public AccionResponse editarDatos(Long id, AccionRequest request) {
        var accion = buscarParaModificar(id);
        var segmento = buscarSegmento(request.segmentoId());
        String nombre = request.nombre().trim();
        if (accionRepository.existsByNombreIgnoreCaseAndIdNot(nombre, id)) {
            throw new RecursoYaExisteException("Ya existe una acción con el nombre: " + nombre);
        }

        var vinculos = accionSegmentoRepository.findByAccion_Id(id);
        var otrosSegmentos = vinculos.stream()
                .filter(v -> !segmento.getId().equals(v.getSegmentoMora().getId()))
                .toList();
        accionSegmentoRepository.deleteAll(otrosSegmentos);
        if (otrosSegmentos.size() == vinculos.size()) {
            vincular(accion, segmento);
        }
        accion.setNombre(nombre);
        return new AccionResponse(id, nombre, accion.getActivo(), List.of(SegmentoMoraResponse.de(segmento)));
    }

    @Transactional
    public void deleteAccion(Long id) {

        Accion accion = buscarParaModificar(id);

        // Las gestiones registradas son historial: la acción se desactiva en lugar de borrarse.
        if (gestionRepository.existsByAccion_Id(id)) {
            throw new ReglaNegocioException(
                    "No se puede eliminar una acción con gestiones registradas; desactivala para dejar de ofrecerla.");
        }
        accionSegmentoRepository.deleteAll(accionSegmentoRepository.findByAccion_Id(id));
        accionRepository.delete(accion);
    }

    private Accion buscarParaModificar(Long id) {
        return accionRepository.bloquearPorId(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("No se encontró la acción con id: " + id));
    }

    private SegmentoMora buscarSegmento(Long id) {
        return segmentoMoraRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe el segmento de mora indicado"));
    }

    private void vincular(Accion accion, SegmentoMora segmento) {
        var vinculo = new AccionSegmento();
        vinculo.setAccion(accion);
        vinculo.setSegmentoMora(segmento);
        accionSegmentoRepository.save(vinculo);
    }

    private AccionResponse mapToResponse(Accion accion) {
        return new AccionResponse(
                accion.getId(),
                accion.getNombre(),
                accion.getActivo(),
                accionSegmentoRepository.findByAccion_Id(accion.getId()).stream()
                        .map(v -> SegmentoMoraResponse.de(v.getSegmentoMora())).toList()
        );
    }
}
