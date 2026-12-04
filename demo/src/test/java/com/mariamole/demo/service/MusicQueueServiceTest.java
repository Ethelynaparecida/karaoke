package com.mariamole.demo.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mariamole.demo.model.HistoricoMusica;
import com.mariamole.demo.model.FilaMusica;
import com.mariamole.demo.repository.HistoricoMusicaRepository;
import com.mariamole.demo.repository.FilaMusicaRepository;

@ExtendWith(MockitoExtension.class)
class MusicQueueServiceTest {

    @Mock
    private HistoricoMusicaRepository historicoRepository;

    @Mock
    private FilaMusicaRepository filaMusicaRepository;

    @Mock
    private PlayerStateService playerStateService;

    private MusicQueueService service;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(filaMusicaRepository.findAllByOrderByPosicaoAsc()).thenReturn(List.of());
        service = new MusicQueueService(historicoRepository, filaMusicaRepository, playerStateService);
    }

    @Test
    void deveRetornarTop10MaisPedidasDosUltimos30Dias() {
        LocalDateTime agora = LocalDateTime.now();

        when(historicoRepository.findByHorarioCadastroBetweenOrderByHorarioCadastroDesc(any(), any()))
            .thenReturn(List.of(
                new HistoricoMusica("Ana", "111", "v1", "Believer", agora.minusDays(5)),
                new HistoricoMusica("Bia", "222", "v2", "Believer", agora.minusDays(7)),
                new HistoricoMusica("Carlos", "333", "v3", "Someone Like You", agora.minusDays(1)),
                new HistoricoMusica("Dani", "444", "v4", "Someone Like You", agora.minusDays(2)),
                new HistoricoMusica("Eli", "555", "v5", "Someone Like You", agora.minusDays(3)),
                new HistoricoMusica("Fabi", "666", "v6", "Hello", agora.minusDays(10))
            ));

        List<Map<String, Object>> resultado = service.getTop10MaisPedidasUltimos30Dias();

        assertFalse(resultado.isEmpty());
        assertEquals("Someone Like You", resultado.get(0).get("titulo"));
        assertEquals(3, resultado.get(0).get("totalPedidos"));
        assertEquals("Believer", resultado.get(1).get("titulo"));
    }

    @Test
    void deveSugerirMusicasPorTextoSemUsarApiDoYoutube() {
        LocalDateTime agora = LocalDateTime.now();

        when(historicoRepository.findByHorarioCadastroBetweenOrderByHorarioCadastroDesc(any(), any()))
            .thenReturn(List.of(
                new HistoricoMusica("Ana", "111", "v1", "Someone Like You", agora.minusDays(1)),
                new HistoricoMusica("Bia", "222", "v2", "Dream On", agora.minusDays(2)),
                new HistoricoMusica("Carlos", "333", "v3", "Believer", agora.minusDays(3))
            ));

        List<Map<String, Object>> resultado = service.sugerirMusicasPorTexto("bel");

        assertFalse(resultado.isEmpty());
        assertEquals("Believer", resultado.get(0).get("titulo"));
    }

    @Test
    void deveLimitarSugestoesAoUltimoPeriodoDe40Dias() {
        LocalDateTime agora = LocalDateTime.now();

        when(historicoRepository.findByHorarioCadastroBetweenOrderByHorarioCadastroDesc(any(), any()))
            .thenReturn(List.of(
                new HistoricoMusica("Ana", "111", "v1", "Someone Like You", agora.minusDays(10)),
                new HistoricoMusica("Bia", "222", "v2", "Believer", agora.minusDays(70))
            ));

        List<Map<String, Object>> resultado = service.sugerirMusicasPorTexto("bel");

        assertFalse(resultado.isEmpty());
        assertEquals(1, resultado.size());
        assertEquals("Believer", resultado.get(0).get("titulo"));
    }

    @Test
    void deveIncluirThumbnailUrlNasSugestoesLocais() {
        LocalDateTime agora = LocalDateTime.now();

        HistoricoMusica historico = new HistoricoMusica("Ana", "111", "v1", "Believer", agora.minusDays(1));
        historico.setThumbnailUrl("https://i.ytimg.com/vi/v1/hqdefault.jpg");

        when(historicoRepository.findByHorarioCadastroBetweenOrderByHorarioCadastroDesc(any(), any()))
            .thenReturn(List.of(historico));

        List<Map<String, Object>> resultado = service.sugerirMusicasPorTexto("bel");

        assertFalse(resultado.isEmpty());
        assertEquals("https://i.ytimg.com/vi/v1/hqdefault.jpg", resultado.get(0).get("thumbnailUrl"));
    }

    @Test
    void deveLimparMensagemDeCancelamentoQuandoUsuarioAdicionaNovaMusica() {
        service.addSong("111", "v1", "Música antiga", "https://img.example.com/antiga.jpg", "Ana", "127.0.0.1");
        service.cancelarMusica("111", "Música removida pela administração");

        service.addSong("111", "v2", "Nova música", "https://img.example.com/novo.jpg", "Ana", "127.0.0.1");

        assertEquals(null, service.checarMensagemCancelamento("111"));
    }

    @Test
    void deveTrocarMusicaAntigaPorMusicaNovaMantendoAPosição() {
        service.addSong("111", "v1", "Música já na fila", "https://img.example.com/antiga.jpg", "Ana", "127.0.0.1");
        service.addSong("222", "v2", "Segunda música", "https://img.example.com/v2.jpg", "Bia", "127.0.0.1");
        service.addSong("333", "v3", "Terceira música", "https://img.example.com/v3.jpg", "Carlos", "127.0.0.1");

        String musicaAntiga = service.getSnapshotDaFila().get(2).getTitulo();
        String videoAntigo = service.getSnapshotDaFila().get(2).getVideoId();
        int tamanhoAntes = service.getQueueSize();
        int posicaoAntes = service.getPosicaoPorTelefone("333");

        int posicaoDepois = service.replaceSong(
            "333",
            "v-nova",
            "Música nova selecionada",
            "https://img.example.com/nova.jpg",
            "Carlos",
            "127.0.0.1"
        );

        assertEquals("Terceira música", musicaAntiga);
        assertEquals("v3", videoAntigo);
        assertEquals(posicaoAntes, posicaoDepois);
        assertEquals(2, posicaoDepois);
        assertEquals(tamanhoAntes, service.getQueueSize());
        assertEquals("Música nova selecionada", service.getSnapshotDaFila().get(2).getTitulo());
        assertEquals("v-nova", service.getSnapshotDaFila().get(2).getVideoId());
        assertEquals("Carlos", service.getSnapshotDaFila().get(2).getNomeUsuario());
    }

    @Test
    void naoDevePermitirTrocaQuandoUsuarioEstaEntreAsProximasPosicoes() {
        service.addSong("111", "v1", "Primeira", "Ana", "127.0.0.1");
        service.addSong("222", "v2", "Segunda", "Bia", "127.0.0.1");

        int resultado = service.replaceSong(
            "222", "v4", "Nova música", null,
            "Bia", "127.0.0.1"
        );

        assertEquals(1, resultado);
        assertEquals("Segunda", service.getSnapshotDaFila().get(1).getTitulo());
    }

    @Test
    void deveRestaurarFilaPersistidaNaInicializacao() {
        FilaMusica persistida = new FilaMusica(
            0, "333", "Carlos", "v3", "Música restaurada",
            "https://img.example.com/v3.jpg", false, LocalDateTime.now()
        );

        when(filaMusicaRepository.findAllByOrderByPosicaoAsc()).thenReturn(List.of(persistida));

        MusicQueueService restaurado = new MusicQueueService(
            historicoRepository, filaMusicaRepository, playerStateService
        );
        restaurado.init();

        assertEquals(1, restaurado.getQueueSize());
        assertEquals("Música restaurada", restaurado.getSnapshotDaFila().get(0).getTitulo());
        assertEquals(0, restaurado.getPosicaoPorTelefone("333"));
    }

    @Test
    void deveRemoverMusicaQuePermaneceuMaisDe24HorasNaFila() {
        service.addSong("111", "v1", "Música antiga", "Ana", "127.0.0.1");

        var musicas = service.getSnapshotDaFila();
        musicas.get(0).setHorarioEntrada(LocalDateTime.now().minusHours(25));

        service.removerMusicasExpiradas();

        assertEquals(0, service.getQueueSize());
        assertEquals(-1, service.getPosicaoPorTelefone("111"));
    }
}
