package com.mariamole.demo.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.mariamole.demo.model.Usuario;
import com.mariamole.demo.repository.UsuarioRepository;

import org.springframework.beans.factory.annotation.Autowired;
import java.util.Map;
import java.time.LocalDateTime;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@RestController
@RequestMapping("/api") 
@CrossOrigin(origins = "*") 
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final UsuarioRepository usuarioRepository;
    
    @Autowired
    public AuthController(UsuarioRepository usuarioRepository) {
        this.usuarioRepository = usuarioRepository;
    }
    @PostMapping("/login")
    public ResponseEntity<?> loginUser(@RequestBody Map<String, String> payload) {
        
        String nome = payload.get("nome");
        String email = payload.get("email");
        String telefone = payload.get("telefone");

        if (nome == null || email == null || telefone == null) {
            return ResponseEntity.badRequest().body("Dados de login incompletos.");
        }
        Optional<Usuario> optUsuario = usuarioRepository.findByTelefone(telefone);

        if (optUsuario.isPresent()) {
            Usuario usuarioExistente = optUsuario.get();
            usuarioExistente.setNome(nome);
            usuarioExistente.setEmail(email);
            usuarioExistente.setUltimoLogin(LocalDateTime.now());
            usuarioRepository.save(usuarioExistente);
            log.info("AUTH_ACTION action=LOGIN result=SUCCESS type=RETURNING userId={} userName={} emailDomain={}",
                maskUserId(telefone), nome, getEmailDomain(email));
        } else {
            Usuario novoUsuario = new Usuario(nome, email, telefone); 
            usuarioRepository.save(novoUsuario);
            log.info("AUTH_ACTION action=LOGIN result=SUCCESS type=NEW_USER userId={} userName={} emailDomain={}",
                maskUserId(telefone), nome, getEmailDomain(email));
        }
        
        return ResponseEntity.ok().body("Login bem-sucedido.");
    }

    private String maskUserId(String userId) {
        if (userId == null || userId.isEmpty()) {
            return "-";
        }
        int visible = Math.min(4, userId.length());
        return "*".repeat(Math.max(0, userId.length() - visible)) + userId.substring(userId.length() - visible);
    }

    private String getEmailDomain(String email) {
        if (email == null || !email.contains("@")) {
            return "-";
        }
        return email.substring(email.indexOf('@') + 1);
    }
}