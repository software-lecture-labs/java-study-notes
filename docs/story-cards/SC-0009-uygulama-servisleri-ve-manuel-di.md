---
id: SC-0009
title: Uygulama Servisleri, Manuel DI ve Composition Root
category: Application Architecture
tags:
  - application-service
  - service-layer
  - dependency-injection
  - composition-root
  - clock-injection
  - cdi
  - use-case
related_chapters:
  - java-chapter-10.md
---

# Uygulama Servisleri, Manuel DI ve Composition Root

- **Category:** Application Architecture
- **Tags:** `application-service` `service-layer` `dependency-injection` `composition-root` `clock-injection` `cdi` `use-case`

---

## Hikaye

[Strategy, Specification, Repository ve Mapper desenlerini incelediğimiz hikayede](SC-0007-strategy-specification-repository-ve-mapper.md) `Order` nesnesini, `OrderRepository`'yi ve `OrderMapper`'ı ayrı yerlere koymuştuk. Ancak gerçek bir uygulamada bir HTTP isteği veya mesaj kuyruğu geldiğinde tüm bu parçaları sıraya koyup çalıştıracak bir orkestratöre ihtiyaç duyarız. Komutu al -> müşteriyi ve siparişi yükle -> `order.confirm()` veya `order.ship(date)` kararını domain'e bırak -> kaydet -> özet raporu dön.

Eğer bu orkestrasyonu doğrudan REST Controller veya `main` metodu içine yazarsak, iş akışı sunum katmanına sıkışır. Bunun yerine bir **Application Service** *(Service Layer)* katmanı (`OrderService`) oluştururuz. Buradaki altın kural şudur; `OrderService` hiçbir iş kuralı *(ör. "kargo tarihi sipariş tarihinden önce olamaz")* bilmez ve sadece akışı koordine eder.

Peki `OrderService` ihtiyaç duyduğu `OrderRepository`, `OrderFactory`, `OrderMapper` ve `Clock` nesnelerini nereden alacak? Eğer kendi içinde `new InMemoryOrderRepository()` veya `LocalDate.now()` şeklinde çağrılar yaparsa, testlerde sahte bir veritabanı veya sabit bir tarih kullanmak mümkün olmaz. Bu yüzden **Constructor Injection** uygularız ve tüm `new` çağrılarını uygulamanın en dışındaki tek bir noktaya, yani bir **Composition Root** (`SalesModule`) sınıfına toplarız. Böylece Spring veya Jakarta CDI gibi bir DI container'ın arka planda neyi otomatikleştirdiğini çıplak gözle de görmüş oluruz.

### Repoda Nerede?

* `week10-application-services-and-di` içinde:
  * `sales.api` paketinde yalnızca JDK tiplerinden oluşan `PlaceOrderCommand` ve `OrderLineRequest` `record`'ları tanımlanmıştır; istemci hiçbir domain tipini bilmez.
  * `sales.application.OrderService` beş bağımlılığını (`OrderRepository`, `CustomerRepository`, `OrderFactory`, `OrderMapper`, `Clock`) yapıcı *(constructor)* üzerinden alır.
  * `ship(int orderId)` metodu `LocalDate.now()` yerine `LocalDate.now(clock)` kullanır; testlerde `SteppingClock` enjekte edilerek zaman deterministik biçimde kontrol edilir.
  * `app` modülündeki `SalesModule` bir **Composition Root** olarak tüm bağımlılık grafiğini tek yerde kurar ve dışarıya yalnızca hazır servisleri sunar.

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **İnce Koordinasyon Katmanı:** Domain bazlı iş kuralları `Order` içinde kalırken, kullanım senaryoları *(use cases)* net ve tek bir akışta (`placeOrder`, `confirm`, `ship`, `cancel`) toplanır.
- **Deterministik ve Hızlı Testler:** `Clock` ve `OrderRepository` gibi enstrümanlar dışarıdan enjekte edildiği için `OrderServiceTest` veritabanı olmadan ve gerçek saati beklemeden milisaniyeler içinde çalışabilir.
- **Framework Bağımsızlığı:** `OrderService` hiçbir `@Inject`, `@Service` veya `@Autowired` anotasyonuna bağımlı değildir. Sade bir Java nesnesi olarak yaşar.
- **Tek Yerden Bağlantı *(Composition Root)*:** Uygulamanın hangi repository veya saat implementasyonuyla çalışacağı tek bir sınıftan (`SalesModule`) değiştirilebilir.

### Eksileri *(Cons)*
- **Manuel Kurulum Yükü:** Bağımlılık sayısı büyüdükçe `SalesModule` içindeki `new` zincirlerini elle yazmak ve sıralamak zahmetli hale gelir *(bu yüzden Bölüm 14'te CDI'a geçilir)*.
- **Servis Sınıfının Büyümesi:** `Aggregate` başına tek bir servis (`OrderService`) yaklaşımında zamanla çok sayıda metot ve bağımlılık tek sınıfta birikebilir.
- **İstemci Sözleşmesi Bakımı:** `PlaceOrderCommand` gibi komut tipleri arttıkça `api` ve `application` arasındaki dönüşüm kodu artar.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **Domain Kurallarını Servise Taşımak *(Fat Service / Anemic Domain)*:** `OrderService` içinde `if (order.status() == OrderStatus.SHIPPED) throw ...` gibi karar yapıları kurgulamaya başlamak. Bu durumda [Domain katmanındaki iş kurallarını ele aldığımız hikayede](SC-0001-domain-katmanindaki-is-kurallari.md) koruduğumuz kapsülleme bozulur ve domain yeniden anemikleşir.
- **Servis İçinde `new` veya `LocalDate.now()` Çağırmak:** Bağımlılıkları içeride somut sınıflarla oluşturmak test edilebilirliği yok eder ve `Composition Root` kullanma amacını bozar.
- **Service Locator Kullanmak:** Bağımlılıkları yapıcı üzerinden açıkça istemek yerine `ServiceLocator.get(OrderRepository.class)` gibi gizli bir yerden çekmek sınıfın gerçek ihtiyaçlarını gizler.

---

## Öğrenciler İçin Düşündürücü Soru

> `OrderService` sınıfı `placeOrder`, `confirm`, `ship`, `cancel` ve `getOrder` işlemlerinin tamamını tek sınıfta topluyor. Uygulama büyüyüp 15 farklı sipariş senaryosu ve her biri için farklı dış servis bağımlılıkları *(ödeme, stok, bildirim)* eklendiğinde, tek bir `OrderService` ile mi devam edersiniz yoksa `PlaceOrderHandler` / `ShipOrderHandler` gibi senaryo başına sınıflara mı bölersiniz? Bunun için ne gibi bedeller *(trade-off)* ödenir?

---

## Kaynaklar

1. **Katalog:** Martin Fowler — *Service Layer* *(Patterns of Enterprise Application Architecture)*  
   https://martinfowler.com/eaaCatalog/serviceLayer.html
2. **Kitap:** Mark Seemann & Steven van Deursen — *Dependency Injection: Principles, Practices, and Patterns* (Manning, 2019) — *Composition Root & Constructor Injection* bölümleri.
3. **Repo İçi İlgili Notlar:**
   - [Bölüm 10: Uygulama Servisleri ve Manuel Dependency Injection](../../java-chapter-10.md)
