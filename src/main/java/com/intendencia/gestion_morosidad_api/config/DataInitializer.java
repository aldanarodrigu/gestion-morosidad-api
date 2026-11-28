package com.intendencia.gestion_morosidad_api.config;

import com.intendencia.gestion_morosidad_api.modules.auth.PoliticaPassword;
import com.intendencia.gestion_morosidad_api.modules.usuario.Rol;
import com.intendencia.gestion_morosidad_api.modules.usuario.Usuario;
import com.intendencia.gestion_morosidad_api.modules.usuario.UsuarioRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.env.Environment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.time.Instant;

@Configuration
public class DataInitializer {
    // La clave local conocida debe cambiarse en el primer ingreso, pero no vence: una base de desarrollo
    // puede quedar días sin usarse y no debe perder el acceso al administrador.
    static final Instant CAMBIO_SIN_VENCIMIENTO = Instant.parse("9999-12-31T23:59:59Z");
    static final String PERFILES_DESARROLLO = "local | dev";

    @Bean
    CommandLineRunner initAdmin(
            UsuarioRepository usuarioRepository,
            PasswordEncoder passwordEncoder,
            Environment ambiente,
            @Value("${ADMIN_BOOTSTRAP_PASSWORD:}") String passwordInicial
    ) {
        return args -> {

            // Solo en una base sin usuarios: si el admin se renombra, no se recrea con la contraseña por defecto.
            if (usuarioRepository.count() == 0) {

                String password = passwordInicial;
                // La clave conocida solo se usa con un perfil de desarrollo declarado explícitamente:
                // un jar arrancado sin perfil en un servidor expuesto no debe crear admin/admin123.
                boolean perfilDesarrollo = ambiente.matchesProfiles(PERFILES_DESARROLLO)
                        && !ambiente.matchesProfiles("prod");
                boolean claveConocida = password.isEmpty() && perfilDesarrollo;
                if (claveConocida) {
                    password = "admin123";
                } else {
                    if (password.isEmpty()) {
                        throw new IllegalStateException("Definí ADMIN_BOOTSTRAP_PASSWORD para crear el administrador "
                                + "inicial, o arrancá con el perfil local para usar la cuenta de prueba.");
                    }
                    PoliticaPassword.validarNueva(password);
                }

                Usuario admin = new Usuario();

                admin.setUsername("admin");
                admin.setPassword(passwordEncoder.encode(password));
                admin.setRoles(java.util.Set.of(Rol.ADMINISTRADOR));
                admin.setActivo(true);
                if (claveConocida) admin.setPasswordTemporalHasta(CAMBIO_SIN_VENCIMIENTO);

                usuarioRepository.save(admin);
            }
        };
    }
}