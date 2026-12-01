package com.mariamole.demo.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.mariamole.demo.model.FilaMusica;

public interface FilaMusicaRepository extends JpaRepository<FilaMusica, Long> {

  List<FilaMusica> findAllByOrderByPosicaoAsc();
}
