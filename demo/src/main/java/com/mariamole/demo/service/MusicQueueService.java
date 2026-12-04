package com.mariamole.demo.service;

import com.mariamole.demo.model.FilaMusica;
import com.mariamole.demo.model.HistoricoMusica;
import com.mariamole.demo.model.MusicaFila;
import com.mariamole.demo.repository.FilaMusicaRepository;
import com.mariamole.demo.repository.HistoricoMusicaRepository;
import jakarta.annotation.PostConstruct;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class MusicQueueService {

  private static final Logger log = LoggerFactory.getLogger(MusicQueueService.class);

  // Fila em memória e as dependências
  private final List<MusicaFila> songQueue = new CopyOnWriteArrayList<>();
  private final HistoricoMusicaRepository historicoRepository;
  private final FilaMusicaRepository filaMusicaRepository;
  private final PlayerStateService playerStateService;
  
  // AQUI ESTAVA O ERRO: Agora está Map<String, CancelamentoInfo> corretamente
  private final Map<String, CancelamentoInfo> mensagensCancelamento = new ConcurrentHashMap<>();
  
  private String errorVideoId = null;
  private String errorVideoUrl = null;
  private String errorMessage = null;
  private String errorUserName = null;

  @Autowired
  public MusicQueueService(
    HistoricoMusicaRepository historicoRepository,
    FilaMusicaRepository filaMusicaRepository,
    PlayerStateService playerStateService
  ) {
    this.historicoRepository = historicoRepository;
    this.filaMusicaRepository = filaMusicaRepository;
    this.playerStateService = playerStateService;
  }

  @PostConstruct
  public void init() {
    // Carregar fila da base de dados ao iniciar o serviço
    List<FilaMusica> filasCarregadas = filaMusicaRepository.findAllByOrderByPosicaoAsc();
    songQueue.clear();

    for (FilaMusica fila : filasCarregadas) {
      MusicaFila musicaFila = new MusicaFila(
        fila.getVideoId(),
        fila.getTitulo(),
        fila.getThumbnailUrl(),
        fila.getNomeUsuario(),
        fila.getTelefoneUsuario()
      );
      musicaFila.setJaTocou(fila.isJaTocou());
      if (fila.getHorarioEntrada() != null) {
        musicaFila.setHorarioEntrada(fila.getHorarioEntrada());
      }
      songQueue.add(musicaFila);
    }
    log.info("Fila de músicas carregada da base de dados. Total de músicas na fila: {}", songQueue.size());
  }

  public int addSong(String telefone, String videoId, String titulo, String nome, String ipUsuario) {
    return addSong(telefone, videoId, titulo, null, nome, ipUsuario);
  }

  public int addSong(String telefone, String videoId, String titulo, String thumbnailUrl, String nome, String ipUsuario) {
    mensagensCancelamento.remove(telefone);

    boolean jaTemMusica = songQueue
      .stream()
      .anyMatch(m -> m.getTelefoneUsuario().equals(telefone) && !m.isJaTocou());
    if (jaTemMusica) {
      log.warn("QUEUE_ACTION action=ADD result=DUPLICATE userId={} queueSize={} position=-1", maskUserId(telefone), getQueueSize());
      return -2; 
    }

    boolean wasQueueEmpty = songQueue.isEmpty();
    MusicaFila novaMusica = new MusicaFila(videoId, titulo, thumbnailUrl, nome, telefone);
    songQueue.add(novaMusica);
    persistirFila();
    int position = getPosicaoPorTelefone(telefone);
    log.info("QUEUE_ACTION action=ADD result=SUCCESS userId={} userName={} videoId={} title={} position={} queueSize={}",
      maskUserId(telefone), nome, videoId, titulo, position, getQueueSize());

    if (wasQueueEmpty) {
      playerStateService.pause();
    }

    try {
      HistoricoMusica historico = new HistoricoMusica(
        nome,
        telefone,
        videoId,
        titulo,
        thumbnailUrl,
        LocalDateTime.now()
      );
      
      historico.setIpUsuario(ipUsuario);
      
      historicoRepository.save(historico);
    } catch (Exception e) {
      System.err.println("Falha ao salvar no histórico: " + e.getMessage());
    }

    log.info("Música adicionada à fila: {} - Usuário: {}", titulo, telefone);
    return getPosicaoPorTelefone(telefone);
  }

  private String maskUserId(String userId) {
    if (userId == null || userId.isEmpty()) {
      return "-";
    }
    int visible = Math.min(4, userId.length());
    return "*".repeat(Math.max(0, userId.length() - visible)) + userId.substring(userId.length() - visible);
  }

  public boolean cancelarMusica(String telefone, String mensagemAdmin) {
    Optional<MusicaFila> musicaCancelada = songQueue
      .stream()
      .filter(m -> m.getTelefoneUsuario().equals(telefone) && !m.isJaTocou())
      .findFirst();

    if (musicaCancelada.isPresent()) {
      MusicaFila musica = musicaCancelada.get();
      int previousPosition = getPosicaoPorTelefone(telefone);
      songQueue.remove(musica);

      String motivoSalvar = (
          mensagemAdmin != null && !mensagemAdmin.trim().isEmpty()
        )
        ? mensagemAdmin
        : "Sem justificação";

      log.info("QUEUE_ACTION action=CANCEL result=SUCCESS source=ADMIN userId={} userName={} videoId={} title={} previousPosition={} queueSize={}",
        maskUserId(telefone), musica.getNomeUsuario(), musica.getVideoId(), musica.getTitulo(), previousPosition, getQueueSize());

      LocalDateTime dataBaseParaDesbloqueio = LocalDateTime.now();

      try {
        Optional<HistoricoMusica> optHistorico = historicoRepository.findFirstByVideoIdAndTelefoneUsuarioAndHorarioExibicaoIsNullOrderByHorarioCadastroDesc(
          musica.getVideoId(),
          telefone
        );

        if (optHistorico.isPresent()) {
          HistoricoMusica historico = optHistorico.get();
          historico.setMotivoCancelamento(motivoSalvar);
          historicoRepository.save(historico);

          if (historico.getHorarioCadastro() != null) {
            dataBaseParaDesbloqueio = historico.getHorarioCadastro();
          }

          System.out.println(
            "ADMIN: Música " +
            musica.getTitulo() +
            " cancelada. Motivo: " +
            motivoSalvar
          );
        }
      } catch (Exception e) {
        System.err.println( "Falha ao salvar motivo no histórico: " + e.getMessage() );
      }


      mensagensCancelamento.put(
        telefone,
        new CancelamentoInfo(motivoSalvar, dataBaseParaDesbloqueio)
      );

      log.info("Música cancelada: {} - Usuário: {} - Motivo: {}", musica.getTitulo(), telefone, motivoSalvar);
      return true;
    }

    return false;
  }

  public String checarMensagemCancelamento(String telefone) {
    CancelamentoInfo info = mensagensCancelamento.get(telefone);

    if (info != null) {
      if (LocalDateTime.now().isAfter(info.dataReferencia.plusHours(24))) {
        mensagensCancelamento.remove(telefone);
        return null;
      }
      return info.mensagem;
    }
    return null;
  }

  public Optional<MusicaFila> getNextSong() {
    Optional<MusicaFila> nextSongOpt = songQueue
      .stream()
      .filter(m -> !m.isJaTocou())
      .findFirst();

    nextSongOpt.ifPresent(this::atualizarHorarioExibicao); // Marca o início da exibição no DB

    return nextSongOpt;
  }

  public boolean completeSong(String videoId) {
    Optional<MusicaFila> completedSong = songQueue
      .stream()
      .filter(musica ->
        musica.getVideoId().equals(videoId) && !musica.isJaTocou()
      )
      .findFirst();

    completedSong.ifPresent(musica -> musica.setJaTocou(true));

    boolean removed = songQueue.removeIf(musica ->
      musica.getVideoId().equals(videoId) && musica.isJaTocou()
    );

    if (removed) {
      playerStateService.pause(); // Pausa o player para aguardar o admin
      log.info("Música concluída: {} - VideoId: {}", completedSong.get().getTitulo(), videoId);
      persistirFila();
      return true;
    }
    return false;
  }

  public boolean removeSongByUserId(String userId) {
    if (userId == null || userId.isEmpty()) {
      return false;
    }

    Optional<MusicaFila> musicaPendente = songQueue
      .stream()
      .filter(musica -> userId.equals(musica.getTelefoneUsuario()) && !musica.isJaTocou())
      .findFirst();

    if (musicaPendente.isPresent()) {
      MusicaFila musica = musicaPendente.get();
      int previousPosition = getPosicaoPorTelefone(userId);
      songQueue.remove(musica);
      mensagensCancelamento.remove(userId);

      log.info("QUEUE_ACTION action=LOGOUT result=SUCCESS userId={} userName={} videoId={} title={} previousPosition={} queueSize={}",
        maskUserId(userId), musica.getNomeUsuario(), musica.getVideoId(), musica.getTitulo(), previousPosition, getQueueSize());

      try {
        Optional<HistoricoMusica> optHistorico = historicoRepository.findFirstByVideoIdAndTelefoneUsuarioAndHorarioExibicaoIsNullOrderByHorarioCadastroDesc(
          musica.getVideoId(),
          userId
        );

        if (optHistorico.isPresent()) {
          HistoricoMusica historico = optHistorico.get();
          historico.setMotivoCancelamento("Usuário saiu da fila (Logout)");
          historicoRepository.save(historico);
        }
      } catch (Exception e) {
        log.error("QUEUE_ACTION action=LOGOUT result=HISTORY_ERROR userId={} error={}",
          maskUserId(userId), e.getMessage(), e);
      }

      persistirFila();

      return true;
    }

    log.warn("QUEUE_ACTION action=LOGOUT result=NOT_FOUND userId={} queueSize={}",
      maskUserId(userId), getQueueSize());
    return false;
  }

  public boolean pularMusicaAtual() {
    Optional<MusicaFila> musicaParaPularOpt = songQueue
      .stream()
      .filter(m -> !m.isJaTocou())
      .findFirst();

    if (musicaParaPularOpt.isPresent()) {
      MusicaFila musicaParaPular = musicaParaPularOpt.get();
      musicaParaPular.setJaTocou(true);
      songQueue.remove(musicaParaPular);
      persistirFila();
      this.errorVideoId = null;
      this.errorVideoUrl = null;
      this.errorMessage = null;
      this.errorUserName = null;
      playerStateService.skip();
      log.info("QUEUE_ACTION action=SKIP result=SUCCESS source=ADMIN userId={} userName={} videoId={} title={} previousPosition=0 queueSize={}",
        maskUserId(musicaParaPular.getTelefoneUsuario()), musicaParaPular.getNomeUsuario(),
        musicaParaPular.getVideoId(), musicaParaPular.getTitulo(), getQueueSize());
      return true;
    }

    log.warn("QUEUE_ACTION action=SKIP result=NOT_FOUND source=ADMIN");
    return false;
  }

  public void adicionarMusicaComoAdmin(MusicaFila musica) {
    songQueue.add(musica);
    persistirFila();
    log.info("QUEUE_ACTION action=ADD result=SUCCESS source=ADMIN userId={} userName={} videoId={} title={} position={} queueSize={}",
      maskUserId(musica.getTelefoneUsuario()), musica.getNomeUsuario(), musica.getVideoId(),
      musica.getTitulo(), getPosicaoPorTelefone(musica.getTelefoneUsuario()), getQueueSize());
  }

  public List<MusicaFila> getSnapshotDaFila() {
    return songQueue
      .stream()
      .filter(m -> !m.isJaTocou())
      .limit(6)
      .collect(Collectors.toList());
  }

  public int getPosicaoPorTelefone(String telefone) {
    List<MusicaFila> filaPorTocar = songQueue
      .stream()
      .filter(m -> !m.isJaTocou())
      .collect(Collectors.toList());

    for (int i = 0; i < filaPorTocar.size(); i++) {
      if (filaPorTocar.get(i).getTelefoneUsuario().equals(telefone)) {
        return i;
      }
    }
    return -1;
  }

  private void atualizarHorarioExibicao(MusicaFila musica) {
    try {
      Optional<HistoricoMusica> optHistorico = historicoRepository.findFirstByVideoIdAndTelefoneUsuarioAndHorarioExibicaoIsNullOrderByHorarioCadastroDesc(
        musica.getVideoId(),
        musica.getTelefoneUsuario()
      );

      if (optHistorico.isPresent()) {
        HistoricoMusica historico = optHistorico.get();
        historico.setHorarioExibicao(LocalDateTime.now());
        historicoRepository.save(historico);
      }
    } catch (Exception e) {
      log.error("QUEUE_ACTION action=DISPLAY_TIME result=HISTORY_ERROR videoId={} userId={} error={}",
        musica.getVideoId(), maskUserId(musica.getTelefoneUsuario()), e.getMessage(), e);
    }
  }

  public List<MusicaFila> getAllSongsInQueue() {
    return songQueue;
  }

  public List<Map<String, Object>> getTop10MaisPedidasUltimos30Dias() {
    LocalDateTime agora = LocalDateTime.now();
    LocalDateTime inicio = agora.minusDays(30);

    List<HistoricoMusica> historico = historicoRepository.findByHorarioCadastroBetweenOrderByHorarioCadastroDesc(inicio, agora);

    Map<String, Long> contagemPorTitulo = historico.stream()
      .filter(HistoricoMusica::isDisponivel)
      .filter(item -> item.getTitulo() != null && !item.getTitulo().isBlank())
      .collect(Collectors.groupingBy(HistoricoMusica::getTitulo, Collectors.counting()));

    return contagemPorTitulo.entrySet().stream()
      .map(entry -> {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("titulo", entry.getKey());
        item.put("totalPedidos", entry.getValue().intValue());

        HistoricoMusica primeiroRegistro = historico.stream()
          .filter(musica -> musica.getTitulo() != null && musica.getTitulo().equalsIgnoreCase(entry.getKey()))
          .findFirst()
          .orElse(null);

        item.put("videoId", primeiroRegistro != null ? primeiroRegistro.getVideoId() : "");
        item.put("thumbnailUrl", primeiroRegistro != null ? primeiroRegistro.getThumbnailUrl() : "");
        return item;
      })
      .sorted((a, b) -> Integer.compare((Integer) b.get("totalPedidos"), (Integer) a.get("totalPedidos")))
      .limit(10)
      .collect(Collectors.toList());
  }

  public List<Map<String, Object>> sugerirMusicasPorTexto(String query) {
    String termoBusca = normalizeText(query);
    if (termoBusca.isBlank()) {
      return List.of();
    }

    LocalDateTime agora = LocalDateTime.now();
    LocalDateTime inicio = agora.minusDays(40);
    List<HistoricoMusica> historico = historicoRepository.findByHorarioCadastroBetweenOrderByHorarioCadastroDesc(inicio, agora);
    Map<String, Map<String, Object>> sugestoesUnicas = new LinkedHashMap<>();

    historico.stream()
      .filter(item -> item.getTitulo() != null && !item.getTitulo().isBlank())
      .filter(item -> item.isDisponivel())
      .forEach(item -> {
        String titulo = item.getTitulo();
        int score = calcularScoreTitulo(titulo, termoBusca);
        if (score <= 0) {
          return;
        }

        String chaveTitulo = normalizeText(titulo);
        if (!sugestoesUnicas.containsKey(chaveTitulo)) {
          Map<String, Object> sugestao = new LinkedHashMap<>();
          sugestao.put("titulo", titulo);
          sugestao.put("videoId", item.getVideoId());
          sugestao.put("thumbnailUrl", item.getThumbnailUrl());
          sugestao.put("score", score);
          sugestoesUnicas.put(chaveTitulo, sugestao);
        }
      });

    return sugestoesUnicas.values().stream()
      .sorted((a, b) -> Integer.compare((Integer) b.get("score"), (Integer) a.get("score")))
      .limit(10)
      .collect(Collectors.toList());
  }

  private int calcularScoreTitulo(String titulo, String termoBusca) {
    String tituloNormalizado = normalizeText(titulo);

    if (tituloNormalizado.equals(termoBusca)) {
      return 100;
    }
    if (tituloNormalizado.startsWith(termoBusca)) {
      return 90;
    }
    if (tituloNormalizado.contains(termoBusca)) {
      return 80;
    }

    String[] tokens = termoBusca.split("\\s+");
    long tokensEncontrados = Arrays.stream(tokens)
      .filter(token -> !token.isBlank() && tituloNormalizado.contains(token))
      .count();

    if (tokensEncontrados > 0) {
      return (int) (60 + tokensEncontrados * 10);
    }

    return 0;
  }

  private String normalizeText(String value) {
    if (value == null) {
      return "";
    }
    String normalized = Normalizer.normalize(value, Normalizer.Form.NFD);
    normalized = normalized.replaceAll("\\p{M}", "");
    normalized = normalized.toLowerCase();
    normalized = normalized.replaceAll("[^a-z0-9\\s]", " ");
    normalized = normalized.trim();
    normalized = normalized.replaceAll("\\s+", " ");
    return normalized;
  }

  public int getQueueSize() {
    return songQueue.size();
  }

  public void reportVideoError(String videoId, String url, String message, String userName) {
    this.errorVideoId = videoId;
    this.errorVideoUrl = url;
    this.errorMessage = message;
    this.errorUserName = userName;
    log.warn("QUEUE_ACTION action=VIDEO_ERROR result=REPORTED videoId={} userName={} message={}",
      videoId, userName, message);
  }

  public Map<String, String> getErrorStatus() {
    Map<String, String> status = new HashMap<>();
    status.put("errorVideoId", this.errorVideoId);
    status.put("errorVideoUrl", this.errorVideoUrl);
    status.put("errorMessage", this.errorMessage);
    status.put("errorUserName", this.errorUserName);
    return status;
  }

  public boolean resolveErrorAndSkip() {
    boolean skipped = pularMusicaAtual();

    this.errorVideoId = null;
    this.errorVideoUrl = null;
    this.errorMessage = null;
    this.errorUserName = null;

    return skipped;
  }

  public int replaceSong(String telefone, String videoId, String titulo, String thumbnailUrl, String nome, String ipUsuario) {
    if (telefone == null || telefone.isBlank() || videoId == null || videoId.isBlank()) {
      return -1;
    }

    int originalPosition = getPosicaoPorTelefone(telefone);
    if (originalPosition < 2) {
      log.warn("QUEUE_ACTION action=REPLACE result=NOT_ALLOWED userId={} previousPosition={} videoId={} title={}", maskUserId(telefone), originalPosition, videoId, titulo);
      return originalPosition;
    }

    for (int i = 0; i < songQueue.size(); i++) {
      MusicaFila antiga = songQueue.get(i);
      if (!antiga.isJaTocou() && telefone.equals(antiga.getTelefoneUsuario())) {
        try {
          Optional<HistoricoMusica> historicoAntigo = historicoRepository.findFirstByVideoIdAndTelefoneUsuarioAndHorarioExibicaoIsNullOrderByHorarioCadastroDesc(
            antiga.getVideoId(), telefone
          );
          if (historicoAntigo.isPresent()) {
            HistoricoMusica registro = historicoAntigo.get();
            registro.setMotivoCancelamento("Usuário trocou a música");
            historicoRepository.save(registro);
          }
        } catch (Exception e) {
          log.error("QUEUE_ACTION action=REPLACE result=OLD_HISTORY_ERROR userId={} error={}", maskUserId(telefone), e.getMessage(), e);
        }

        MusicaFila nova = new MusicaFila(videoId, titulo, thumbnailUrl, nome, telefone);
        songQueue.set(i, nova);
        persistirFila();

        try {
          HistoricoMusica historicoNovo = new HistoricoMusica(
            nome, telefone, videoId, titulo, thumbnailUrl, LocalDateTime.now()
          );
          historicoNovo.setIpUsuario(ipUsuario);
          historicoRepository.save(historicoNovo);
        } catch (Exception e) {
          log.error("QUEUE_ACTION action=REPLACE result=NEW_HISTORY_ERROR userId={} error={}", maskUserId(telefone), e.getMessage(), e);
        }

        log.info("QUEUE_ACTION action=REPLACE result=SUCCESS userId={} userName={} oldVideoId={} oldTitle={} newVideoId={} newTitle={} position={} queueSize={}",
          maskUserId(telefone), nome, antiga.getVideoId(), antiga.getTitulo(), videoId, titulo,
          originalPosition, getQueueSize());
        return originalPosition;
      }
    }

    log.warn("QUEUE_ACTION action=REPLACE result=NOT_FOUND userId={} queueSize={}", maskUserId(telefone), getQueueSize());
    return -1;
  }

  private synchronized void persistirFila() {
    try {
      filaMusicaRepository.deleteAll();

      int posicao = 0;
      for (MusicaFila musica : songQueue) {
        if (musica.isJaTocou()) {
          continue;
        }

        FilaMusica fila = new FilaMusica(
          posicao++,
          musica.getTelefoneUsuario(),
          musica.getNomeUsuario(),
          musica.getVideoId(),
          musica.getTitulo(),
          musica.getThumbnailUrl(),
          false,
          musica.getHorarioEntrada() != null ? musica.getHorarioEntrada() : LocalDateTime.now()
        );
        filaMusicaRepository.save(fila);
      }

      log.info("QUEUE_PERSISTENCE action=SYNC result=SUCCESS queueSize={} ", getQueueSize());
    } catch (Exception e) {
      log.error("QUEUE_PERSISTENCE action=SYNC result=ERROR queueSize={} error={}",
        getQueueSize(), e.getMessage(), e);
    }
  }

  private static class CancelamentoInfo {

    String mensagem;
    LocalDateTime dataReferencia;

    CancelamentoInfo(String mensagem, LocalDateTime dataReferencia) {
      this.mensagem = mensagem;
      this.dataReferencia = dataReferencia;
    }
  }

  public synchronized boolean marcarVideoIndisponivel(String videoId) {
    if (videoId == null || videoId.isBlank()) {
      return false;
    }

    boolean removidoDaFila = songQueue.removeIf(musica ->
      videoId.equals(musica.getVideoId()) && !musica.isJaTocou()
    );

    int registrosMarcados = 0;
    try {
      List<HistoricoMusica> registros = historicoRepository.findByVideoId(videoId);
      for (HistoricoMusica registro : registros) {
        registro.setDisponivel(false);
        registro.setHorarioUltimaValidacao(LocalDateTime.now());
        registro.setMotivoCancelamento("Vídeo indisponível ou removido do YouTube");
        registrosMarcados++;
      }
      if (!registros.isEmpty()) {
        historicoRepository.saveAll(registros);
      }
    } catch (Exception e) {
      log.error("YOUTUBE_AVAILABILITY action=MARK_UNAVAILABLE result=HISTORY_ERROR videoId={} error={}",
        videoId, e.getMessage(), e);
    }

    persistirFila();

    log.warn("YOUTUBE_AVAILABILITY action=MARK_UNAVAILABLE result=SUCCESS videoId={} removedFromQueue={} historyRecords={}",
      videoId, removidoDaFila, registrosMarcados);

    return removidoDaFila || registrosMarcados > 0;
  }

  @Scheduled(fixedDelay = 3600000)
  public synchronized void removerMusicasExpiradas() {
    LocalDateTime limite = LocalDateTime.now().minusHours(24);

    List<MusicaFila> expiradas = songQueue.stream()
      .filter(musica -> !musica.isJaTocou())
      .filter(musica -> musica.getHorarioEntrada() != null)
      .filter(musica -> musica.getHorarioEntrada().isBefore(limite))
      .toList();

    if (expiradas.isEmpty()) {
      return;
    }

    for (MusicaFila musica : expiradas) {
      songQueue.remove(musica);

      try {
        Optional<HistoricoMusica> historico = historicoRepository
          .findFirstByVideoIdAndTelefoneUsuarioAndHorarioExibicaoIsNullOrderByHorarioCadastroDesc(
            musica.getVideoId(), musica.getTelefoneUsuario()
          );

        if (historico.isPresent()) {
          historico.get().setMotivoCancelamento("Removida automaticamente por permanecer mais de 24 horas na fila");
          historicoRepository.save(historico.get());
        }
      } catch (Exception e) {
        log.error("QUEUE_ACTION action=EXPIRE result=HISTORY_ERROR videoId={} userId={} error={}",
          musica.getVideoId(), maskUserId(musica.getTelefoneUsuario()), e.getMessage(), e);
      }

      log.info("QUEUE_ACTION action=EXPIRE result=SUCCESS userId={} videoId={} title={} hoursInQueue=>24",
        maskUserId(musica.getTelefoneUsuario()), musica.getVideoId(), musica.getTitulo());
    }

    persistirFila();
  }
}