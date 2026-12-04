package com.mariamole.demo.service;

import java.io.IOException;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.google.api.client.googleapis.json.GoogleJsonResponseException;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.jackson2.JacksonFactory;
import com.google.api.services.youtube.YouTube;
import com.google.api.services.youtube.model.SearchListResponse;
import com.google.api.services.youtube.model.SearchResult;
import com.google.api.services.youtube.model.VideoListResponse;
import com.google.api.services.youtube.model.PageInfo;

import jakarta.annotation.PostConstruct;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mariamole.demo.repository.HistoricoMusicaRepository;

@Service
public class YouTubeService {

  private static final Logger log = LoggerFactory.getLogger(YouTubeService.class);

  @Value("${youtube.api.keys}")
  private List<String> apiKeys;

  private YouTube youtube;
  private final String APPLICATION_NAME = "MariamoleKaraokeApp";

  private final AtomicInteger currentKeyIndex = new AtomicInteger(0);
  private final AtomicLong quotaUsedToday = new AtomicLong(0);

  private static final Duration SEARCH_CACHE_TTL = Duration.ofMinutes(5);
  private static final int SEARCH_CACHE_MAX_ENTRIES = 300;

  private final Map<String, CachedSearch> searchCache = new LinkedHashMap<>(SEARCH_CACHE_MAX_ENTRIES, 0.75f, true);

  private final HistoricoMusicaRepository historicoMusicaRepository;

  private static class CachedSearch {
    private final List<SearchResult> items;
    private final PageInfo pageInfo;
    private final String nextPageToken;
    private final String prevPageToken;
    private final String etag;
    private final Instant expiresAt;

    private CachedSearch(
      List<SearchResult> items,
      PageInfo pageInfo,
      String nextPageToken,
      String prevPageToken,
      String etag,
      Instant expiresAt
    ) {
      this.items = items;
      this.pageInfo = pageInfo;
      this.nextPageToken = nextPageToken;
      this.prevPageToken = prevPageToken;
      this.etag = etag;
      this.expiresAt = expiresAt;
    }

    boolean isExpired() {
      return Instant.now().isAfter(expiresAt);
    }
  }

  @PostConstruct
  public void init() {
    this.youtube =
      new YouTube.Builder(
        new NetHttpTransport(),
        JacksonFactory.getDefaultInstance(),
        request -> {}
      )
        .setApplicationName(APPLICATION_NAME)
        .build();
  }

  @Autowired
  public YouTubeService(HistoricoMusicaRepository historicoMusicaRepository) {
    this.historicoMusicaRepository = historicoMusicaRepository;
  }

  public SearchListResponse search(String query) throws IOException {
    String normalizedCacheKey = normalizeSearchText(query);
    SearchListResponse cachedResponse = getCachedSearch(normalizedCacheKey);
    if (cachedResponse != null) {
      cachedResponse.setItems(filterAvailableSearchResults(cachedResponse.getItems()));
      log.info("YOUTUBE_SEARCH action=CACHE_HIT query={} cacheEntries={} availableCount={}",
        query, searchCache.size(), cachedResponse.getItems() == null ? 0 : cachedResponse.getItems().size());
      return cachedResponse;
    }

    if (currentKeyIndex.get() >= apiKeys.size()) {
      log.error("ROTAÇÃO DE CHAVES: Todas as chaves do YouTube atingiram a cota.");
      throw new IOException(
        "Todas as chaves da API do YouTube atingiram a cota."
      );
    }

    String activeKey = apiKeys.get(currentKeyIndex.get());


    try {
      YouTube.Search.List searchRequest = youtube
        .search()
        .list(Collections.singletonList("snippet"));
      searchRequest.setKey(activeKey);
      searchRequest.setQ(query);
      searchRequest.setType(Collections.singletonList("video"));
      searchRequest.setMaxResults(30L);
      searchRequest.setVideoEmbeddable("true");

      SearchListResponse response = searchRequest.execute();

      response.setItems(rankSearchResults(response.getItems(), query));
      response.setItems(filterAvailableSearchResults(response.getItems()));
      int resultCount = response.getItems() == null ? 0 : response.getItems().size();
      quotaUsedToday.addAndGet(100);

      if (resultCount == 0 && hasKaraokeTerm(query)) {
        String baseQuery = removeKaraokeTerm(query);

        String[] fallbackTerms = {"letra", "lyrics", "instrumental"};
        for (String fallbackTerm : fallbackTerms) {
          if (baseQuery.isBlank()) {
            break;
          }

          String fallbackQuery = baseQuery + " " + fallbackTerm;
          log.info("YOUTUBE_SEARCH action=FALLBACK reason=EMPTY_KARAOKE_RESULTS originalQuery={} fallbackQuery={} fallbackTerm={} keyIndex={}",
            query, fallbackQuery, fallbackTerm, currentKeyIndex.get());

          YouTube.Search.List fallbackRequest = youtube
            .search()
            .list(Collections.singletonList("snippet"));
          fallbackRequest.setKey(activeKey);
          fallbackRequest.setQ(fallbackQuery);
          fallbackRequest.setType(Collections.singletonList("video"));
          fallbackRequest.setMaxResults(30L);
          fallbackRequest.setVideoEmbeddable("true");

          SearchListResponse fallbackResponse = fallbackRequest.execute();
          fallbackResponse.setItems(rankSearchResults(fallbackResponse.getItems(), fallbackQuery));
          fallbackResponse.setItems(filterAvailableSearchResults(fallbackResponse.getItems()));
          int fallbackCount = fallbackResponse.getItems() == null ? 0 : fallbackResponse.getItems().size();
          quotaUsedToday.addAndGet(100);


          if (fallbackCount > 0) {
            log.info("YOUTUBE_SEARCH action=FALLBACK result=SUCCESS fallbackTerm={} query={} resultCount={} keyIndex={} quotaUsed={}",
              fallbackTerm, fallbackQuery, fallbackCount, currentKeyIndex.get(), quotaUsedToday.get());
            putCachedSearch(normalizeSearchText(query), fallbackResponse);
            return fallbackResponse;
          }

          log.info("YOUTUBE_SEARCH action=FALLBACK result=EMPTY fallbackTerm={} query={} keyIndex={}",
            fallbackTerm, fallbackQuery, currentKeyIndex.get());
        }

        log.warn("YOUTUBE_SEARCH action=FALLBACK result=EMPTY_ALL fallbackBaseQuery={} keyIndex={}",
          baseQuery, currentKeyIndex.get());
      }

      log.info("YOUTUBE_SEARCH action=SEARCH result=SUCCESS query={} keyIndex={} resultCount={} quotaUsed={}", query, currentKeyIndex.get(), resultCount, quotaUsedToday.get());

      log.info(
        "LOG COTA: Busca usou 100 unidades (Chave " +
        currentKeyIndex.get() +
        "). Total: " +
        quotaUsedToday.get()
      );

      putCachedSearch(normalizedCacheKey, response);

      return response;
    } catch (GoogleJsonResponseException e) {
      boolean isQuotaError = e
        .getDetails()
        .getErrors()
        .stream()
        .anyMatch(err ->
          "quotaExceeded".equals(err.getReason()) ||
          "rateLimitExceeded".equals(err.getReason())
        );

      if (
        (e.getStatusCode() == 403 || e.getStatusCode() == 429) && isQuotaError
      ) {
        int failedIndex = currentKeyIndex.get();
        log.warn(
          "AVISO: Cota da Chave " +
          failedIndex +
          " excedida (Status " +
          e.getStatusCode() +
          ")."
        );

        if (currentKeyIndex.compareAndSet(failedIndex, failedIndex + 1)) {
          log.info(
            "ROTAÇÃO: Mudando para a próxima chave (Índice " +
            (failedIndex + 1) +
            ")."
          );
        }

        return search(query);
      } else {
        log.error("YOUTUBE_SEARCH action=SEARCH result=ERROR query={} keyIndex={} status={} reason={}",
          query, currentKeyIndex.get(), e.getStatusCode(), e.getDetails(), e);
        throw e;
      }
    }
  }

  public VideoListResponse getVideoDetails(String videoId) throws IOException {
    if (currentKeyIndex.get() >= apiKeys.size()) {
      log.error("ROTAÇÃO DE CHAVES: Todas as chaves do YouTube atingiram a cota.");
      throw new IOException(
        "Todas as chaves da API do YouTube atingiram a cota."
      );
    }

    String activeKey = apiKeys.get(currentKeyIndex.get());

    try {
      YouTube.Videos.List videoRequest = youtube
        .videos()
        .list(java.util.Arrays.asList("snippet", "status", "contentDetails"));
      videoRequest.setKey(activeKey);
      videoRequest.setId(Collections.singletonList(videoId));
      VideoListResponse response = videoRequest.execute();
      quotaUsedToday.addAndGet(1);
      log.info(
        "LOG COTA: Details usou 1 unidade (Chave " +
        currentKeyIndex.get() +
        "). Total: " +
        quotaUsedToday.get()
      );

      return response;
    } catch (GoogleJsonResponseException e) {
      if (
        e.getStatusCode() == 403 &&
        e
          .getDetails()
          .getErrors()
          .stream()
          .anyMatch(err -> "quotaExceeded".equals(err.getReason()))
      ) {
        log.warn(
          "AVISO: Cota da Chave " +
          currentKeyIndex.get() +
          " excedida. A rodar para a próxima chave."
        );
        currentKeyIndex.incrementAndGet();

        return getVideoDetails(videoId);
      } else {
        throw e;
      }
    }
  }

  public boolean isVideoAvailable(String videoId) throws IOException {
    if (videoId == null || videoId.trim().isEmpty()) {
      return false;
    }

    VideoListResponse response = getVideoDetails(videoId);
    if (response.getItems() == null || response.getItems().isEmpty()) {
      log.info("YOUTUBE_AVAILABILITY action=CHECK result=NOT_FOUND videoId={}", videoId);
      return false;
    }

    com.google.api.services.youtube.model.Video video = response.getItems().get(0);
    if (video.getStatus() == null) {
      log.warn("YOUTUBE_AVAILABILITY action=CHECK result=UNKNOWN_STATUS videoId={}", videoId);
      return false;
    }

    String privacyStatus = video.getStatus().getPrivacyStatus();
    Boolean embeddable = video.getStatus().getEmbeddable();

    boolean available = "public".equalsIgnoreCase(privacyStatus)
      && Boolean.TRUE.equals(embeddable);

    log.info("YOUTUBE_AVAILABILITY action=CHECK result={} videoId={} privacyStatus={} embeddable={}",
      available ? "AVAILABLE" : "UNAVAILABLE", videoId, privacyStatus, embeddable);

    return available;
  }

  public long getCurrentQuotaUsage() {
    return quotaUsedToday.get();
  }

  @Scheduled(cron = "0 0 8 * * ?", zone = "UTC") // 8:00 UTC = ~Meia-noite na Califórnia
  public void resetQuotaCounter() {
    System.out.println(
      "SCHEDULER: A resetar contadores. Cota antiga: " + quotaUsedToday.get()
    );

    quotaUsedToday.set(0);
    currentKeyIndex.set(0);
  }

  public int getNumberOfKeys() {
    if (this.apiKeys == null) {
      return 0;
    }
    return this.apiKeys.size();
  }

  private boolean hasKaraokeTerm(String query) {
    if (query == null) {
      return false;
    }
    String normalized = query.toLowerCase().replace("karaokê", "karaoke");
    return normalized.matches(".*\\bkaraoke\\b.*");
  }

  private String removeKaraokeTerm(String query) {
    if (query == null) {
      return "";
    }
    return query
      .replaceAll("(?i)\\bkaraok[eê]\b", "")
      .replaceAll("\\s+", " ")
      .trim();
  }

  private List<String> normalizeAndSortTitles(List<String> titles) {
    List<String> normalizedTitles = new ArrayList<>();
    for (String title : titles) {
      String normalizedTitle = Normalizer
        .normalize(title, Normalizer.Form.NFD)
        .replaceAll("[^\\p{ASCII}]", "")
        .toLowerCase(Locale.ROOT)
        .trim();
      normalizedTitles.add(normalizedTitle);
    }

    Collections.sort(normalizedTitles, Comparator.naturalOrder());
    return normalizedTitles;
  }

  private List<SearchResult> rankSearchResults(List<SearchResult> items, String query) {
    if (items == null || items.isEmpty()) {
      return List.of();
    }

    String normalizedQuery = normalizeSearchText(removeKaraokeTerm(query));

    List<SearchResult> ranked = new ArrayList<>();
    for (SearchResult item : items) {
      if (item == null || item.getSnippet() == null) {
        continue;
      }

      String title = normalizeSearchText(item.getSnippet().getTitle());
      String channel = normalizeSearchText(item.getSnippet().getChannelTitle());

      if (isClearlyImpropriate(title)) {
        continue;
      }

      int score = calculateSearchRelevance(title, channel, normalizedQuery);
      if (score < 20) {
        continue;
      }

      ranked.add(item);
    }

    ranked.sort((left, right) -> {
      int rightScore = calculateSearchRelevance(
        normalizeSearchText(right.getSnippet().getTitle()),
        normalizeSearchText(right.getSnippet().getChannelTitle()),
        normalizedQuery
      );
      int leftScore = calculateSearchRelevance(
        normalizeSearchText(left.getSnippet().getTitle()),
        normalizeSearchText(left.getSnippet().getChannelTitle()),
        normalizedQuery
      );
      return Integer.compare(rightScore, leftScore);
    });

    return ranked;
  }

  private int calculateSearchRelevance(String title, String channel, String normalizedQuery) {
    int score = 0;

    if (title.contains("karaoke")) {
      score += 80;
    }
    if (title.contains("instrumental") || title.contains("instrumental version") || title.contains("backing track")) {
      score += 45;
    }
    if (title.contains("lyrics") || title.contains("letra") || title.contains("lyric video")) {
      score += 30;
    }
    if (title.contains("acoustic") || title.contains("acustica")) {
      score += 20;
    }

    if (!normalizedQuery.isBlank() && title.contains(normalizedQuery)) {
      score += 40;
    }

    String[] queryWords = normalizedQuery.split("\\s+");
    for (String word : queryWords) {
      if (word.length() >= 3 && title.contains(word)) {
        score += 8;
      }
    }

    if (channel.contains("karaoke")) {
      score += 25;
    }

    if (title.contains("official video") || title.contains("music video") || title.contains("clipe oficial")) {
      score -= 40;
    }
    if (title.contains("live") || title.contains("ao vivo") || title.contains("concert")) {
      score -= 35;
    }
    if (title.contains("reaction") || title.contains("reacts") || title.contains("review") || title.contains("tutorial")) {
      score -= 50;
    }

    return score;
  }

  private boolean isClearlyImpropriate(String title) {
    return title.contains("shorts")
      || title.contains("trailer")
      || title.contains("reaction")
      || title.contains("reacts")
      || title.contains("review")
      || title.contains("tutorial")
      || title.contains("how to play")
      || title.contains("glitchless")
      || title.contains("drum cover")
      || title.contains("guitar cover")
      || title.contains("piano cover");
  }

  private String normalizeSearchText(String value) {
    if (value == null) {
      return "";
    }

    String normalized = Normalizer.normalize(value, Normalizer.Form.NFD)
      .replaceAll("\\p{M}", "")
      .toLowerCase(Locale.ROOT);

    return normalized
      .replaceAll("[^a-z0-9\\s]", " ")
      .replaceAll("\\s+", " ")
      .trim();
  }

  private synchronized SearchListResponse getCachedSearch(String cacheKey) {
    if (cacheKey == null || cacheKey.isBlank()) {
      return null;
    }

    CachedSearch cached = searchCache.get(cacheKey);
    if (cached == null) {
      return null;
    }

    if (Instant.now().isAfter(cached.expiresAt)) {
      searchCache.remove(cacheKey);
      return null;
    }

    SearchListResponse response = new SearchListResponse();
    response.setItems(cached.items);
    response.setPageInfo(cached.pageInfo);
    response.setNextPageToken(cached.nextPageToken);
    response.setPrevPageToken(cached.prevPageToken);
    response.setEtag(cached.etag);
    return response;
  }

  private synchronized void putCachedSearch(String cacheKey, SearchListResponse response) {
    if (cacheKey == null || cacheKey.isBlank() || response == null) {
      return;
    }

    while (searchCache.size() >= SEARCH_CACHE_MAX_ENTRIES) {
      String oldestKey = searchCache.keySet().iterator().next();
      searchCache.remove(oldestKey);
    }

    searchCache.put(cacheKey, new CachedSearch(
      response.getItems() == null ? List.of() : new ArrayList<>(response.getItems()),
      response.getPageInfo(),
      response.getNextPageToken(),
      response.getPrevPageToken(),
      response.getEtag(),
      Instant.now().plus(SEARCH_CACHE_TTL)
    ));
  }

  public List<SearchResult> filterAvailableSearchResults(List<SearchResult> searchResults) throws IOException {
    if (searchResults == null || searchResults.isEmpty()) {
      return List.of();
    }

    List<String> videoIds = searchResults.stream()
      .filter(result -> result.getId() != null && result.getId().getVideoId() != null)
      .map(result -> result.getId().getVideoId())
      .distinct()
      .limit(30)
      .toList();

    if (videoIds.isEmpty()) {
      return List.of();
    }

    YouTube.Videos.List videoRequest = youtube
      .videos()
      .list(java.util.Arrays.asList("snippet", "status", "contentDetails"));
    videoRequest.setKey(apiKeys.get(currentKeyIndex.get()));
    videoRequest.setId(videoIds);

    VideoListResponse details = videoRequest.execute();
    quotaUsedToday.addAndGet(videoIds.size() == 1 ? 1 : 1);

    java.util.Set<String> availableIds;
    if (details.getItems() != null) {
      availableIds = details.getItems().stream()
        .filter(video -> video.getStatus() != null)
        .filter(video -> "public".equalsIgnoreCase(video.getStatus().getPrivacyStatus()))
        .filter(video -> Boolean.TRUE.equals(video.getStatus().getEmbeddable()))
        .map(com.google.api.services.youtube.model.Video::getId)
        .filter(java.util.Objects::nonNull)
        .collect(java.util.stream.Collectors.toSet());
    } else {
      availableIds = java.util.Collections.emptySet();
    }

    List<SearchResult> filtered = searchResults.stream()
      .filter(result -> result.getId() != null)
      .filter(result -> availableIds.contains(result.getId().getVideoId()))
      .toList();

    log.info("YOUTUBE_AVAILABILITY action=BATCH_FILTER originalCount={} availableCount={} unavailableCount={}",
      searchResults.size(), filtered.size(), searchResults.size() - filtered.size());

    java.util.Set<String> returnedIds = details.getItems() == null
      ? java.util.Set.of()
      : details.getItems().stream()
          .map(com.google.api.services.youtube.model.Video::getId)
          .filter(java.util.Objects::nonNull)
          .collect(java.util.stream.Collectors.toSet());

    for (String videoId : videoIds) {
      if (!returnedIds.contains(videoId) || !availableIds.contains(videoId)) {
        try {
          java.util.List<com.mariamole.demo.model.HistoricoMusica> registros =
            historicoMusicaRepository.findByVideoId(videoId);
          for (com.mariamole.demo.model.HistoricoMusica registro : registros) {
            registro.setDisponivel(false);
            registro.setHorarioUltimaValidacao(java.time.LocalDateTime.now());
            registro.setMotivoCancelamento("Vídeo indisponível ou removido do YouTube");
          }
          if (!registros.isEmpty()) {
            historicoMusicaRepository.saveAll(registros);
          }
        } catch (Exception e) {
          log.error("YOUTUBE_AVAILABILITY action=MARK_UNAVAILABLE result=HISTORY_ERROR videoId={} error={}",
            videoId, e.getMessage(), e);
        }
      }
    }

    return filtered;
  }

  public java.util.Set<String> getAvailableVideoIds(List<String> videoIds) throws IOException {
    if (videoIds == null || videoIds.isEmpty()) {
      return java.util.Set.of();
    }

    List<String> uniqueIds = videoIds.stream()
      .filter(id -> id != null && !id.isBlank())
      .distinct()
      .limit(50)
      .toList();

    if (uniqueIds.isEmpty()) {
      return java.util.Set.of();
    }

    YouTube.Videos.List videoRequest = youtube
      .videos()
      .list(java.util.Arrays.asList("snippet", "status", "contentDetails"));
    videoRequest.setKey(apiKeys.get(currentKeyIndex.get()));
    videoRequest.setId(uniqueIds);

    VideoListResponse details = videoRequest.execute();
    quotaUsedToday.addAndGet(1);

    if (details.getItems() == null) {
      return java.util.Set.of();
    }

    return details.getItems().stream()
      .filter(video -> video.getStatus() != null)
      .filter(video -> "public".equalsIgnoreCase(video.getStatus().getPrivacyStatus()))
      .filter(video -> Boolean.TRUE.equals(video.getStatus().getEmbeddable()))
      .map(com.google.api.services.youtube.model.Video::getId)
      .filter(java.util.Objects::nonNull)
      .collect(java.util.stream.Collectors.toSet());
  }
}
