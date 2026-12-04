package com.mariamole.demo.model;

import java.time.LocalDateTime;

public class MusicaFila {
    
    private String videoId;
    private String titulo; 
    private String thumbnailUrl;
    private String nomeUsuario; 
    private String telefoneusuario; 
    private boolean jaTocou;
    private LocalDateTime horarioEntrada;

    public MusicaFila(String videoId, String titulo, String nomeUsuario, String telefoneusuario) {
        this(videoId, titulo, null, nomeUsuario, telefoneusuario);
    }

    public MusicaFila(String videoId, String titulo, String thumbnailUrl, String nomeUsuario, String telefoneusuario) {
        this.videoId = videoId;
        this.titulo = titulo;
        this.thumbnailUrl = thumbnailUrl;
        this.nomeUsuario = nomeUsuario;
        this.telefoneusuario = telefoneusuario;
        this.jaTocou = false;
        this.horarioEntrada = LocalDateTime.now();
    }

    public String getTelefoneUsuario() {
        return telefoneusuario;
    }

    public String getNomeUsuario() {
        return nomeUsuario;
    }
    
    public String getVideoId() {
        return videoId;
    }

    public String getTitulo() {
        return titulo;
    }

    public String getThumbnailUrl() {
        return thumbnailUrl;
    }

    public void setThumbnailUrl(String thumbnailUrl) {
        this.thumbnailUrl = thumbnailUrl;
    }
    
    public boolean isJaTocou() {
        return jaTocou;
    }

    public void setJaTocou(boolean jaTocou) {
        this.jaTocou = jaTocou;
    }

    public LocalDateTime getHorarioEntrada() {
        return horarioEntrada;
    }

    public void setHorarioEntrada(LocalDateTime horarioEntrada) {
        this.horarioEntrada = horarioEntrada;
    }
}
