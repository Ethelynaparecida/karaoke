package com.mariamole.demo.model;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "fila_musicas")
public class FilaMusica {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false)
  private Integer posicao;

  @Column(nullable = false)
  private String telefoneUsuario;

  private String nomeUsuario;

  @Column(nullable = false)
  private String videoId;

  @Column(nullable = false)
  private String titulo;

  private String thumbnailUrl;
  private boolean jaTocou;

  @Column(nullable = false)
  private LocalDateTime horarioEntrada;

  public FilaMusica() {}

  public FilaMusica(
    Integer posicao,
    String telefoneUsuario,
    String nomeUsuario,
    String videoId,
    String titulo,
    String thumbnailUrl,
    boolean jaTocou,
    LocalDateTime horarioEntrada
  ) {
    this.posicao = posicao;
    this.telefoneUsuario = telefoneUsuario;
    this.nomeUsuario = nomeUsuario;
    this.videoId = videoId;
    this.titulo = titulo;
    this.thumbnailUrl = thumbnailUrl;
    this.jaTocou = jaTocou;
    this.horarioEntrada = horarioEntrada;
  }

  public Long getId() { return id; }
  public Integer getPosicao() { return posicao; }
  public void setPosicao(Integer posicao) { this.posicao = posicao; }
  public String getTelefoneUsuario() { return telefoneUsuario; }
  public String getNomeUsuario() { return nomeUsuario; }
  public String getVideoId() { return videoId; }
  public String getTitulo() { return titulo; }
  public String getThumbnailUrl() { return thumbnailUrl; }
  public boolean isJaTocou() { return jaTocou; }
  public LocalDateTime getHorarioEntrada() { return horarioEntrada; }
}
