---
id: SC-0012
title: HTTP Boundary, DTO, Validasyon ve Hata Sözleşmeleri
category: API & Boundary Design
tags:
  - http-boundary
  - dto
  - validation
  - bean-validation
  - rfc-9457
  - problem-details
  - error-handling
related_chapters:
  - java-chapter-13.md
---

# HTTP Boundary, DTO, Validasyon ve Hata Sözleşmeleri

- **Category:** API & Boundary Design
- **Tags:** `http-boundary` `dto` `validation` `bean-validation` `rfc-9457` `problem-details` `error-handling`

---

## Hikaye

[Persistence boundary ve JDBC yapısını kurduğumuz hikayede](SC-0011-persistence-boundary-jdbc-ve-flyway.md) verileri kalıcı hale getirmiştik. Şimdi sistemi dış dünyaya *(HTTP/REST)* açma zamanı. Bunun için `Order` nesnesini doğrudan JSON olarak dışarı dönmek veya REST controller içinde `OrderService` nesnesini doğrudan çağırmak düşünülebilir. Bu yaklaşımda olası iki sorun vardır;

1. **Sınır İhlali *(Boundary Leak)*:** HTTP katmanı `domain` veya `application` detaylarını bilir hale gelir ve yarın bir gün `Order` içinde bir alan değiştiğinde tüm API istemcileri kırılır.
2. **Tutarsız Validasyon ve Hata Dili:** İstemci bozuk bir JSON gönderdiğinde, `quantity` eksi geldiğinde veya `SHIPPED` durumundaki siparişi iptal etmeye çalıştığında her endpoint farklı formatta cevap dönebilir.

Bunun yerine HTTP sınırını (`rest` paketi) temiz bir adaptör olarak tasarlamayı tercih edebiliriz.

- **Yalnızca `api` Sözleşmesi Görünür:** `rest` paketi `OrderService` veya `Order`'ı değil, yalnızca `api` paketindeki `OrderingFacade` arayüzünü ve DTO'larını tanır *(ADR-0009)*.
- **İki Aşamalı Validasyon:** HTTP sınırında **Bean Validation** (`PlaceOrderRequest` üzerinde `@NotBlank`, `@Positive`, `@Size(max = 50)`) ile *şekil ve biçim* hataları kapıda reddedilir (`400 Bad Request`). Diğer yandan "kargolanmış sipariş iptal edilemez" gibi *duruma bağlı iş kuralları* yine domain içinde kalır.
- **Standart Hata Sözleşmesi *(RFC 9457 - Problem Details)*:** Domain katmanının fırlattığı `DomainException` HTTP yerine sadece kendi türünü (`NOT_FOUND`, `CONFLICT`, `RULE_VIOLATION`) bildirir. `ProblemMapper` bu türleri HTTP durum kodlarına (`404`, `409`, `422`) ve standart `application/problem+json` gövdesine çevirir.

### Repoda Nerede?

* `week13-http-boundary` içinde *(Payara/JAX-RS'e geçmeden önce altyapıyı çıplak gözle görmek için JDK'nın `com.sun.net.httpserver` paketiyle)*:
  * `sales.api.OrderingFacade`: `OrderService`'in uyguladığı arayüzdür; `rest` paketi `application` paketine hiç dokunmadan yalnızca bu arayüzü görür.
  * `sales.rest.PlaceOrderRequest`: Bean Validation (`@NotBlank`, `@NotEmpty`, `@Valid`, `@DecimalMin/@DecimalMax`) anotasyonlarıyla gelen JSON'u doğrular ve `PlaceOrderCommand`'e dönüştürür.
  * `sales.rest.ProblemDetail` ve `ProblemMapper`: `ConstraintViolationException` -> `400`, `JacksonException` -> `400`, `MethodNotAllowed` -> `405`, `DomainException` (`NOT_FOUND` -> `404`, `CONFLICT` -> `409`, `RULE_VIOLATION` -> `422`) ve beklenmeyen hataları (`500`, stack trace gizlenerek) **RFC 9457** formatına çevirir.

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **Protokolden Bağımsız Domain:** `Order` ve `DomainException` HTTP durum kodlarını *(404, 409, 422)* hiç bilmez. Böylece aynı domain yarın gRPC veya Kafka tüketicisi üzerinden de kullanılabilir.
- **Tutarlı ve Makine Tarafından Okunabilir Hatalar *(RFC 9457)*:** İstemciler *(frontend, mobil, entegrasyon servisleri)* her hata durumunda `type`, `title`, `status`, `detail`, `instance` ve alan bazlı `errors` yapısını standart olarak kullanabilir.
- **Kapıda Erken Reddetme *(Fail Fast)*:** Boş müşteri ID'si veya bozuk JSON gibi biçimsel hatalar veritabanına veya domain katmanına hiç ulaşmadan HTTP sınırında yakalanır.
- **Güvenli Hata Bildirimi:** Beklenmeyen 500 hatalarında sunucu iç detayları *(stack trace, SQL mesajları)* log'a yazılır ama istemciye asla sızdırılmaz.

### Eksileri *(Cons)*
- **Çift Katmanlı DTO ve Validasyon İhtiyacı:** Hem HTTP sınırında `PlaceOrderRequest` hem `api` katmanında `PlaceOrderCommand` tanımlamak benzer sınıfların oluşmasına yol açabilir.
- **Validasyon Kurallarının Senkron Tutulması:** Örneğin `MAX_LINES = 50` sınırı hem `PlaceOrderRequest` (`@Size(max = 50)`) hem de `Order` içinde yer aldığında kural değişirse iki yerin de güncellenmesi gerekir.
- **Çerçevesiz *(Manual)* HTTP Sunucusu Zahmeti:** JDK `HttpServer` üzerinde routing, HTTP method kontrolü (`405`) ve JSON serileştirmeyi elle yazmak öğreticidir ama üretim ortamı için JAX-RS *(Bölüm 14)* gibi standartlar kullanılmalıdır.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **Domain Nesnesine `@NotBlank` veya `@JsonProperty` Eklemek:** Domain varlıklarını *(Order, Customer)* JSON veya HTTP validasyon kütüphanelerine bağımlı hale getirmek. ArchUnit testindeki `domain_is_framework_free` kuralı tam olarak bunu engeller.
- **Domain Exception İçinde `HttpStatus` Tutmak:** `throw new OrderNotFoundException(id, 404)` yazmak, alan katmanını HTTP protokolüne bağlar. Bunun yerine `DomainException.Kind` (`NOT_FOUND`, `CONFLICT`, `RULE_VIOLATION`) gibi protokolden bağımsız bir kavram kullanılmalıdır.
- **Her Hatada `200 OK` + `{ success: false }` veya `500` Dönmek:** HTTP durum kodlarını anlamlı kullanmamak ya da yakalanmamış exception'ların stack trace'ini doğrudan istemciye döndürmek *(güvenlik açığı)*.

---

## Öğrenciler İçin Düşündürücü Soru

> `PlaceOrderRequest` içinde `@Size(max = 50)` ile sipariş kalemi sınırını HTTP kapısında kontrol ediyoruz. Aynı kontrolü `MAX_LINES = 50` ile `Order` sınıfının içinde de kullanıyoruz. Bu tekrar sizce kabul edilebilir bir savunma hattı *(defense in depth)* mıdır, yoksa kuralların tek bir yerde yaşamasını bozan bir fazlalık mıdır? Hangi kurallar mutlaka HTTP sınırında, hangileri yalnızca domain içinde kontrol edilmelidir?

---

## Kaynaklar

1. **Standart (IETF):** *RFC 9457 — Problem Details for HTTP APIs* (Obsoletes RFC 7807, July 2023)  
   https://www.rfc-editor.org/rfc/rfc9457.html
2. **Spesifikasyon:** Jakarta Bean Validation *(Hibernate Validator)* — HTTP sınırında bildirimsel girdi doğrulama.
3. **Repo İçi İlgili Notlar:**
   - [Bölüm 13: HTTP Boundary, DTO, Validasyon ve Hata Sözleşmeleri](../../java-chapter-13.md)
   - [ADR-0003: Modül ve Paket Bağımlılıklarının Yönü](../adr/ADR-0003.md)
