package com.mariamole.demo.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class DatabaseMigrationRunner implements ApplicationRunner {

  private static final Logger log = LoggerFactory.getLogger(DatabaseMigrationRunner.class);
  private final JdbcTemplate jdbcTemplate;

  public DatabaseMigrationRunner(JdbcTemplate jdbcTemplate) {
    this.jdbcTemplate = jdbcTemplate;
  }

  @Override
  public void run(ApplicationArguments args) {
    try {
      jdbcTemplate.execute(
        "ALTER TABLE historico_musicas ADD COLUMN IF NOT EXISTS disponivel BOOLEAN NOT NULL DEFAULT TRUE"
      );
      jdbcTemplate.execute(
        "ALTER TABLE historico_musicas ADD COLUMN IF NOT EXISTS horario_ultima_validacao TIMESTAMP"
      );

      jdbcTemplate.execute(
        "CREATE TABLE IF NOT EXISTS fila_musicas (" +
        "id BIGSERIAL PRIMARY KEY, " +
        "posicao INTEGER NOT NULL, " +
        "telefone_usuario VARCHAR(255) NOT NULL, " +
        "nome_usuario VARCHAR(255), " +
        "video_id VARCHAR(255) NOT NULL, " +
        "titulo VARCHAR(255) NOT NULL, " +
        "thumbnail_url VARCHAR(255), " +
        "ja_tocou BOOLEAN NOT NULL DEFAULT FALSE, " +
        "horario_entrada TIMESTAMP NOT NULL)"
      );

      log.info("DATABASE_MIGRATION result=SUCCESS tables=historico_musicas,fila_musicas");
    } catch (Exception e) {
      log.error("DATABASE_MIGRATION result=ERROR error={}", e.getMessage(), e);
    }
  }
}
