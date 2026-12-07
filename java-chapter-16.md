<a id="top"></a>

# Bölüm 16: Transactional Outbox: Domain Olaylarını Güvenilir Şekilde Dağıtmak

<!-- nav:top:start -->
[← Bölüm 15](java-chapter-15.md#top) · [İçindekiler](README.md#top)
<!-- nav:top:end -->

Bölüm 14'te domain olaylarını CDI *(Context and Dependency Injection)* olaylarına devrettik ve gözlemcileri `@Observes(during = TransactionPhase.AFTER_SUCCESS)` ile işaretledik. Böylece geri alınan bir değişiklik sonrası müşteriye bildirim gitmeyecek. [ADR-0010](./docs/adr/ADR-0010.md), *Risk* maddesinde ise şu notu düşmüştük; *"AFTER_SUCCESS gözlemcileri commit'ten sonra çalışır ama bu arada sunucu çökerse bildirim hiç gönderilmez. Teslimat garantisi gereken olaylar için Transactional Outbox deseni gerekir."* Bu bölümde söz konusu riski kapatmanın bir yolunu deneyeceğiz.

Konunun anafikri iki farklı işin tek bir atomik birim olamaması. Siparişin durumu veritabanına yazılıyor, bildirim ise veritabanının dışına *(bir e-posta sunucusuna, bir kuyruğa, başka bir servise)* gidiyor. İkisini aynı transaction'a sokamıyoruz. Bu durum literatürde **çift yazma problemi** *(dual write problem)* olarak da geçiyor. Sıralamayı değiştirmek tek başına çözüm sunmuyor.

| **Sıralama** | **Ne ters gidebilir?** |
| --- | --- |
| Önce bildirim, sonra commit | Commit başarısız olursa müşteri hiç gerçekleşmemiş bir değişiklik için bildirim alır. |
| Önce commit, sonra bildirim | Commit ile bildirim arasında sunucu çökerse ya da bildirim servisi o an cevap vermezse bildirim kaybolur ve kimse fark etmez. |
| Commit ile birlikte olayı da veritabanına yazmak, bildirimi sonra göndermek *(Transactional Outbox)* | Olay siparişle birlikte ya kaydedilir ya da hiç kaydedilmez. Gönderim başarısız olursa olay veritabanında bekler ve tekrar denenir. Bunun bedeli ise aynı bildirimin birden fazla kez gönderilme olasılığıdır. |

**Transactional Outbox** deseninde kullanım senaryosu olayları doğrudan dağıtmaz. Siparişle aynı transaction içinde bir **outbox** tablosuna yazar. Ayrı bir yayıncı *(relay veya dispatcher)* bu tabloyu düzenli aralıklarla okur, bekleyen olayları alıcılarına teslim eder ve teslim edilenleri de işaretler. Gönderim başarısız olursa olay *(event)* tabloda kalır ve bir sonraki turda tekrar denenir.

Bu bölümde aldığımız kararları aşağıdaki gibi özetleyelim.

- Olaylar *(events)*, **outbox** tablosuna **JSON-B** ile JSON formatında yazılacak. Bu nedenle PostgreSQL tarafında `jsonb` türünden bir kolon kullanacağız.
- Gönderici, **Jakarta Concurrency 3.1** paketinin zamanlanmış asenkron metotlarıyla çalışacak.
- Outbox'tan okunan olaylar şimdilik mevcut gözlemcilere *(OrderActivityLog, ShipmentNotificationHandler gibi)* teslim edilecek. Olayları bir mesaj kuyruğuna *(RabbitMQ gibi)* yayınlamayı ise bir başka bahara bırakıyoruz.

Ayrıca bu bölüm boyunca aşağıdaki sorulara da cevap arayacağız.

- Commit'ten sonra çalışan bir gözlemci hata verirse ya da sunucu çökerse ne olur? Bunu kendi uygulamamızda nasıl gösterebiliriz?
- Domain olaylarını veritabanına yazmak domain'i ve ADR-0004 kararlarını nasıl etkiler? **JSON** dönüşümü hangi pakette yapılmalıdır?
- Gönderici ne sıklıkla çalışmalıdır. Bir olayı kaç kez denemeli ve sonunda vazgeçmeliyiz?
- Uygulamanın iki örneği aynı anda çalışıyorsa aynı olayı iki kez göndermelerini nasıl engelleriz?
- *"En az bir kez"* *(at-least-once)* teslimat garantisi alıcıları nasıl etkiler? Aynı olayı iki kez alan bir alıcı nasıl **idempotent** davranır?

## Önce Sorunu Görelim

Bir bildirim servisi her zaman ayakta olmaz. Elektronik posta sunucusu bakıma girer, SMS sağlayıcısının API'si zaman aşımına *(timeout)* uğrar, ağ kısa bir süre kopar vs Uygulamamızın bu durumlarda ne yaptığını görmek için bildirim servisini isteğimize göre *"çökertebilmemiz"* gerekiyor. Bir nevi kaos ortamı simülasyonu diyebiliriz.

### Bildirim Servisini Kapatıp Açmak

**LoggingCustomerNotifier** sınıfı `app` modülünde duruyor ve şimdiye kadar sadece log yazan bir işleve sahipti. Ona bir kesinti anahtarı ekleyelim. Yapılandırmada bir dosya yolu verilmişse ve o dosya diskte varsa servis çalışmıyormuş gibi davranacak ve bir exception nesnesi fırlatacak.

```java
package com.lectures.business.design.app;

import com.lectures.business.design.sales.application.CustomerNotifier;
import jakarta.enterprise.context.Dependent;
import jakarta.inject.Inject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@Dependent
public class LoggingCustomerNotifier implements CustomerNotifier {

    private static final System.Logger LOG = System.getLogger(LoggingCustomerNotifier.class.getName());

    private final Optional<Path> outageFile;

    @Inject
    public LoggingCustomerNotifier(@ConfigProperty(name = "sales.notifier.outage-file") Optional<String> outageFile) {
        this.outageFile = Objects.requireNonNull(outageFile, "outageFile must not be null").map(Path::of);
    }

    @Override
    public void notify(String customerId, String message) {
        if (outageFile.filter(Files::exists).isPresent()) {
            throw new IllegalStateException("notification service is unavailable, " + customerId + " was not notified");
        }
        LOG.log(System.Logger.Level.INFO, "[notify {0}] {1}", customerId, message);
    }
}
```

Dosyanın varlığını her çağrıda kontrol ediyoruz. Böylece sunucuyu yeniden başlatmadan servisi kapatıp açabileceğiz. Bu özellik ileride, gönderilemeyen bildirimlerin servis geri geldiğinde tekrar denendiğini görmek için de işimize yarayacaktır. `sales.notifier.outage-file` anahtarı `Optional<String>` olarak enjekte edildiği için yapılandırmada hiç yoksa ilgili anahtar devre dışı kalır. Üretim ortamında böyle bir dosya aranmaz. Yerel geliştirme için `payara\local.properties` dosyasının sonuna aşağıdaki satırı ekleyelim.

```properties
sales.notifier.outage-file=payara/notifier-down
```

Path bilgisi Payara'yı çalıştırdığımız klasöre *(`src\week16-transactional-outbox`)* göre çözümleniyor.

`notifier-down` dosyası bir kesinti anahtarı gibi çalışmakta. Dosyanın içeriği önemli değil, boş bir dosya olması yeterli. **LoggingCustomerNotifier** sadece dosyanın var olup olmadığına bakar.

| **Komut** *(Payara'yı çalıştırdığımız klasörde)* | **Bildirim servisi** | **Ne olur?** |
| --- | --- | --- |
| `New-Item payara\notifier-down -ItemType File` | Kapalı | Her bildirim denemesi `IllegalStateException` fırlatır. Gerçek hayatta cevap vermeyen bir e-posta veya SMS servisini taklit etmek için kullanıyoruz. |
| `Remove-Item payara\notifier-down` | Açık | Bildirimler normal şekilde log'a `[notify VINET] ...` satırı olarak yazılır. |

Dosyanın varlığı her bildirimde yeniden kontrol edildiği için iki komut arasında Payara'yı yeniden başlatmamız gerekmez. Dosya `src/.gitignore` içinde tanımlı olduğu için yanlışlıkla commit edilmez.

### Kargolanan Ama Haber Verilmeyen Sipariş

Uygulamayı derleyip Payara'yı başlatalım.

```powershell
# src\week16-transactional-outbox klasöründe
mvn clean install
java -jar C:\payara-micro\payara-micro-7.2026.8.jar --nocluster --systemProperties payara\local.properties --deploy app\target\sales.war
```

İkinci bir terminalde bir sipariş oluşturup onaylayalım. Ardından bildirim servisini kapatıp siparişi kargolayalım ve servisi tekrar açalım.

```powershell
# src\week16-transactional-outbox klasöründe
$base = "http://localhost:8080/sales/api/orders"
$body = '{"customerId":"VINET","lines":[{"productId":11,"unitPrice":14.00,"quantity":1}]}'
$id = ($body | curl.exe -s -X POST $base -H "Content-Type: application/json" --data-binary "@-" | ConvertFrom-Json).orderId
curl.exe -s -X POST "$base/$id/confirm"

New-Item payara\notifier-down -ItemType File
curl.exe -s -i -X POST "$base/$id/ship"
Remove-Item payara\notifier-down
```

Kargolama isteği `200 OK` döndü ve yanıttaki durum **SHIPPED**. Veritabanı da aynı şeyi söyleyecektir. Bunu görmek için docker ortamına bağlanarak aşağıdaki sorguyu çalıştırmamız yeterli.

```powershell
docker exec -it java-study-notes-postgres psql -U johndoe -d postgres -c "SELECT order_id, status, shipped_date, version FROM orders WHERE order_id = $id"
```

Bu çalışmanın çıktısı aşağıdakine benzer olacaktır:

![Week 16 - 00](./images/week_16_00.png)

Bu çıktıyı değerlendirmeye çalışalım.

- **Transaction** commit edildi. `AFTER_SUCCESS` gözlemcileri commit'ten sonra çalıştı. Aynı olayın iki gözlemcisinden **OrderActivityLog** başarılı oldu, **ShipmentNotificationHandler** ise hata aldı.
- Commit'ten sonra çalışan bir gözlemcinin hatası transaction'ı geri alamaz, çünkü geri alınacak bir transaction kalmamıştır. **CDI** bu yüzden hatayı sadece log'a yazar ve isteği yapan istemci `HTTP 200 OK` cevabını alır.
- Bildirim servisini tekrar açtık ama hiçbir şey olmadı. Müşteriye kargo bildirimi hiçbir zaman gitmeyecek. Veritabanında bildirimin gönderilmediğine dair bir iz de yok. Elimizdeki tek kanıt, birinin okuması gereken bir hata satırı.

Gözlemci hata vermeseydi bile aynı sonuca ulaşabilirdik. Commit ile gözlemcinin çalışması arasındaki kısa sürede sunucu çökerse *(bir dağıtım sırasında yeniden başlatma, bellek yetersizliği, Kubernetes'in pod'u öldürmesi gibi)* olay sadece bellekte yaşadığı için kaybolacaktı. *(Bu durumu elle zamanlayarak göstermek zor)* Değişiklik kalıcı, olay ise geçici.

Domain olayları şu anda sadece bellekte yaşıyor. Siparişin yeni durumu veritabanında kalıcı ama *bu değişiklik için kime ne haber verilmeli* bilgisi kalıcı değil. **Transactional Outbox** ile bu bilgiyi de siparişle aynı transaction'da kalıcı hale getirmeyi amaçlıyoruz.

## Olayları Siparişle Birlikte Kaydetmek

Yapacağımız ilk iş olayları kalıcı hale getirmek. Kullanım senaryomuz olayları artık CDI'a değil, siparişle aynı transaction içinde bir veritabanı tablosuna yazacak. Bu adımın sonunda olayları güvenle bir şekilde saklayabileceğiz. Lakin henüz kimse onları dağıtmayacak. Göndericiyi bir sonraki adımda yazacağız.

### Şema Güncellemesi: V4 Migration

`db/migration/sales` klasörüne dördüncü migration içeriğini aşağıdaki gibi ekleyelim.

```sql
CREATE TABLE outbox (
    message_id       UUID                      NOT NULL,
    seq_no           BIGINT                    GENERATED BY DEFAULT AS IDENTITY,
    aggregate_id     VARCHAR(30)               NOT NULL,
    event_type       VARCHAR(60)               NOT NULL,
    payload          TEXT                      NOT NULL,
    occurred_at      TIMESTAMP WITH TIME ZONE  NOT NULL,
    attempts         INTEGER                   NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMP WITH TIME ZONE  NOT NULL,
    last_error       VARCHAR(500),
    published_at     TIMESTAMP WITH TIME ZONE,
    CONSTRAINT pk_outbox PRIMARY KEY (message_id),
    CONSTRAINT uq_outbox_seq_no UNIQUE (seq_no)
);

CREATE INDEX ix_outbox_pending ON outbox (published_at, next_attempt_at);
```

Outbox için gerekli tabloyu oluşturuyoruz. Kolonlara ait bilgileri aşağıdaki tabloyla özetleyebiliriz.

| **Kolon** | **Neden var?** |
| --- | --- |
| `message_id` | Mesaj kimliği. Uygulamada `UUID.randomUUID()` ile üretiliyor. Alıcılar aynı mesajı iki kez aldıklarını bu bilgi ile anlayacak. |
| `seq_no` | Mesajların yazılış sırasını belirtiyor. Aynı siparişin **OrderConfirmed** olayı **OrderShipped** olayından önce teslim edilmeli. Veritabanı her satıra artan bir numara verecek *(identity)*. |
| `aggregate_id` ve `event_type` | Mesajın hangi siparişe ait olduğu ve JSON'un nasıl okunacağı bilgisi. |
| `payload` | Olay verisinin JSON hali. |
| `occurred_at` | Olayın kaydedildiği zaman bilgisi. |
| `attempts`, `next_attempt_at`, `last_error` | Gönderim denemelerinin sayısı, bir sonraki denemenin zamanı ve son hatanın açıklaması. Göndericiyi tarafından kullanılacak alanlar. |
| `published_at` | Mesajın teslim edildiği an. Eğer `NULL` ise mesaj bekliyor demektir. |

> Çalışma sırasında çıkan bir problem nedeniyle **payload** kolonunu şimdilik `JSONB` yerine `TEXT` olarak seçtik. Bunu sonradan düzeltmeliyiz.

### Olayın JSON İfadesi Bir Sözleşmedir *(Contract)*

Şunu düşünelim; domain olaylarını `JSON-B` ile doğrudan JSON'a çevirebilir miydik? **OrderShipped** record türünden bir enstrüman ama içindeki **Address** sınıfı ne bir record ne de JavaBean nesnesi. **Money** sınıfındaki **Currency** tipi de `JSON-B`'nin bildiği bir tip değil. Domain sınıflarına `@JsonbCreator` gibi anotasyonlar eklemeyi düşünebiliriz ancak bu durumda ADR-0004 kararını ihlal etmiş oluruz.

Aslında daha önemli bir sebep var; **Outbox** tablosundaki JSON, olay yazıldıktan saatler hatta günler sonra da okunabilir. Arada uygulama yeni bir sürüme geçmiş olabilir. **OrderShipped** record'una yeni bir alan eklemek ya da bir alanın adını değiştirmek, tabloda bekleyen eski mesajları okunamaz hale **getirmemeli**. Bu yüzden JSON'un şekli domain sınıflarından bağımsız bir sözleşme *(contract)* olmalı. Bunun için domain event nesnesi ile JSON arasına record'lar koyabiliriz. Bu amaçla `persistence` paketine aşağıdaki **OrderEventJson** sınıfını ekleyerek devam edelim.

```java
package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.sales.domain.CustomerId;
import com.lectures.business.design.sales.domain.OrderCancelled;
import com.lectures.business.design.sales.domain.OrderConfirmed;
import com.lectures.business.design.sales.domain.OrderEvent;
import com.lectures.business.design.sales.domain.OrderId;
import com.lectures.business.design.sales.domain.OrderShipped;
import com.lectures.business.design.sales.domain.OrderStatus;
import com.lectures.business.design.shared.kernel.Address;
import com.lectures.business.design.shared.kernel.DomainEvent;
import com.lectures.business.design.shared.kernel.Money;
import jakarta.json.bind.Jsonb;
import jakarta.json.bind.JsonbBuilder;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Objects;

public final class OrderEventJson {

    static final String ORDER_CONFIRMED = "OrderConfirmed";
    static final String ORDER_SHIPPED = "OrderShipped";
    static final String ORDER_CANCELLED = "OrderCancelled";

    private static final Jsonb JSONB = JsonbBuilder.create();

    private OrderEventJson() {
    }

    public record Confirmed(int orderId, String customerId, BigDecimal total, String currency) {
    }

    public record Shipped(int orderId, String customerId, LocalDate shippedDate,
            String street, String city, String postalCode, String country) {
    }

    public record Cancelled(int orderId, String customerId, String previousStatus) {
    }

    static OrderEvent orderEvent(DomainEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        if (event instanceof OrderEvent orderEvent) {
            return orderEvent;
        }
        throw new IllegalArgumentException("no outbox format for " + event.getClass().getName());
    }

    static String typeOf(OrderEvent event) {
        return switch (event) {
            case OrderConfirmed confirmed -> ORDER_CONFIRMED;
            case OrderShipped shipped -> ORDER_SHIPPED;
            case OrderCancelled cancelled -> ORDER_CANCELLED;
        };
    }

    static String toJson(OrderEvent event) {
        Object payload = switch (event) {
            case OrderConfirmed e -> new Confirmed(e.orderId().value(), e.customerId().value(),
                    e.total().amount(), e.total().currency().getCurrencyCode());
            case OrderShipped e -> new Shipped(e.orderId().value(), e.customerId().value(), e.shippedDate(),
                    e.destination().street(), e.destination().city(), e.destination().postalCode(),
                    e.destination().country());
            case OrderCancelled e -> new Cancelled(e.orderId().value(), e.customerId().value(),
                    e.previousStatus().name());
        };
        return JSONB.toJson(payload);
    }

    static OrderEvent fromJson(String eventType, String json) {
        Objects.requireNonNull(json, "json must not be null");
        return switch (eventType) {
            case ORDER_CONFIRMED -> {
                Confirmed p = JSONB.fromJson(json, Confirmed.class);
                yield new OrderConfirmed(OrderId.of(p.orderId()), CustomerId.of(p.customerId()),
                        new Money(p.total(), Currency.getInstance(p.currency())));
            }
            case ORDER_SHIPPED -> {
                Shipped p = JSONB.fromJson(json, Shipped.class);
                yield new OrderShipped(OrderId.of(p.orderId()), CustomerId.of(p.customerId()), p.shippedDate(),
                        new Address(p.street(), p.city(), p.postalCode(), p.country()));
            }
            case ORDER_CANCELLED -> {
                Cancelled p = JSONB.fromJson(json, Cancelled.class);
                yield new OrderCancelled(OrderId.of(p.orderId()), CustomerId.of(p.customerId()),
                        OrderStatus.valueOf(p.previousStatus()));
            }
            case null, default -> throw new IllegalArgumentException("unknown event type " + eventType);
        };
    }
}
```

Program kodu ile ilgili şu detayları söyleyebiliriz:

- **typeOf**, **toJson** ve **fromJson** metotları `sealed` **OrderEvent** arayüzü üzerinde `switch` kullanıyor. Yeni bir olay eklenip bu sınıf güncellenmezse derleyici bizi uyarmalı.
- **JSON** tarafındaki record'lar sadece `int`, `String`, `BigDecimal` ve `LocalDate` gibi `JSON-B`'nin doğrudan bildiği tipleri içeriyor. Para birimi ISO kodu, sipariş durumu da enum adı olarak yazılıyor.
- Record'lar ve sınıf `public` olmak zorunda. Yasson *(Payara'nın JSON-B implementasyonu)* paket seviyesindeki bir sınıfın record bileşenlerine erişemiyor ve `Error accessing getter 'total'` hatası veriyor. Dönüşüm metotları ise paket seviyesinde kalıyor.
- `JsonbBuilder.create()` ile oluşturulan **Jsonb** nesnesi `thread-safe` ve oluşturulması maliyetli. Bu yüzden tek bir statik örnek kullanmayı tercih ediyoruz.
- Tanımadığımız bir olay tipiyle karşılaşırsak doğrudan exception fırlatıyoruz.

Tabii buradaki sözleşmenin doğru şekilde uygulanıp uygulanmadığını test etmemiz gerekiyor. Bu amaçlar, `OrderEventJsonTest` sınıfını kullanabiliriz.

```java
package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.sales.domain.CustomerId;
import com.lectures.business.design.sales.domain.OrderCancelled;
import com.lectures.business.design.sales.domain.OrderConfirmed;
import com.lectures.business.design.sales.domain.OrderEvent;
import com.lectures.business.design.sales.domain.OrderId;
import com.lectures.business.design.sales.domain.OrderShipped;
import com.lectures.business.design.sales.domain.OrderStatus;
import com.lectures.business.design.shared.kernel.Address;
import com.lectures.business.design.shared.kernel.DomainEvent;
import com.lectures.business.design.shared.kernel.Money;
import java.time.LocalDate;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderEventJsonTest {

    private static final OrderId ORDER = OrderId.of(10248);
    private static final CustomerId VINET = CustomerId.of("VINET");

    static Stream<OrderEvent> events() {
        return Stream.of(
                new OrderConfirmed(ORDER, VINET, Money.tl("440.00")),
                new OrderShipped(ORDER, VINET, LocalDate.of(1996, 7, 16),
                        new Address("59 rue de l'Abbaye", "Reims", "51100", "France")),
                new OrderCancelled(ORDER, VINET, OrderStatus.CONFIRMED));
    }

    @ParameterizedTest
    @MethodSource("events")
    @DisplayName("every order event survives the trip to JSON and back")
    void roundTrip(OrderEvent event) {
        String type = OrderEventJson.typeOf(event);

        assertThat(OrderEventJson.fromJson(type, OrderEventJson.toJson(event))).isEqualTo(event);
    }

    @Test
    @DisplayName("the stored format is a contract: plain names and values, no domain types")
    void shippedFormat() {
        OrderEvent shipped = new OrderShipped(ORDER, VINET, LocalDate.of(1996, 7, 16),
                new Address("59 rue de l'Abbaye", "Reims", "51100", "France"));

        assertThat(OrderEventJson.toJson(shipped)).isEqualTo(
                "{\"city\":\"Reims\",\"country\":\"France\",\"customerId\":\"VINET\",\"orderId\":10248,"
                + "\"postalCode\":\"51100\",\"shippedDate\":\"1996-07-16\",\"street\":\"59 rue de l'Abbaye\"}");
    }

    @Test
    @DisplayName("an unknown event type is refused instead of being guessed")
    void unknownType() {
        assertThatThrownBy(() -> OrderEventJson.fromJson("OrderRefunded", "{}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("OrderRefunded");
    }

    @Test
    @DisplayName("only order events have an outbox format")
    void otherEventsAreRefused() {
        DomainEvent stranger = new DomainEvent() {
        };

        assertThatThrownBy(() -> OrderEventJson.orderEvent(stranger))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
```

**OrderEventJsonTest** sınıfı her olayın JSON'a çevrilip geri okunduğunda aynı nesneyi verdiğini doğruluyor *(Ayrıca **OrderShipped** olayının **JSON** halini)*. İkinci test, sözleşmenin yanlışlıkla değiştirilmesine karşı bir sigorta. Yasson alanları varsayılan olarak alfabetik sırada yazdığı için beklenen metin de o sırada.

### Outbox Entity'si ve Repository

Outbox için gerekli **repository** sözleşmesi ve okunan mesajı taşıyan **record** türünü ise sırasıyla aşağıdaki gibi yazabiliriz.

```java
package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.shared.kernel.DomainEvent;
import java.util.List;

public interface OutboxRepository {

    void append(List<? extends DomainEvent> events);

    List<OutboxMessage> pending(int limit);
}
```

OutboxMessage record;

```java
package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.shared.kernel.DomainEvent;
import java.util.Objects;
import java.util.UUID;

public record OutboxMessage(UUID messageId, String eventType, DomainEvent event, int attempts) {

    public OutboxMessage {
        Objects.requireNonNull(messageId, "messageId must not be null");
        Objects.requireNonNull(eventType, "eventType must not be null");
        Objects.requireNonNull(event, "event must not be null");
    }
}
```

**OutboxEntity** tablodaki her kolonu bir alana eşliyor.

```java
package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.sales.domain.OrderEvent;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Entity
@Table(name = "outbox")
public class OutboxEntity {

    @Id
    @Column(name = "message_id")
    private UUID messageId;

    @Column(name = "seq_no", insertable = false, updatable = false)
    private Long seqNo;

    @Column(name = "aggregate_id", nullable = false, length = 30)
    private String aggregateId;

    @Column(name = "event_type", nullable = false, length = 60)
    private String eventType;

    @Column(name = "payload", nullable = false)
    private String payload;

    @Column(name = "occurred_at", nullable = false)
    private OffsetDateTime occurredAt;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private OffsetDateTime nextAttemptAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "published_at")
    private OffsetDateTime publishedAt;

    protected OutboxEntity() {
    }

    static OutboxEntity pending(OrderEvent event, Instant now) {
        OutboxEntity entity = new OutboxEntity();
        entity.messageId = UUID.randomUUID();
        entity.aggregateId = String.valueOf(event.orderId().value());
        entity.eventType = OrderEventJson.typeOf(event);
        entity.payload = OrderEventJson.toJson(event);
        entity.occurredAt = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        entity.nextAttemptAt = entity.occurredAt;
        return entity;
    }

    OutboxMessage toMessage() {
        return new OutboxMessage(messageId, eventType, OrderEventJson.fromJson(eventType, payload), attempts);
    }
}
```

`seq_no` kolonunun değerini veritabanı veriyor. Alan `insertable = false, updatable = false` olarak işaretli. JPA *(Java Persistence API)* bu kolonu tamamen okuma amaçlı kullanıyor. Yani hiçbir zaman yazmıyor, sadece okuyor.

**JpaOutboxRepository** sınıfının içeriği ise şöyle.

```java
package com.lectures.business.design.sales.persistence;

import com.lectures.business.design.shared.kernel.DomainEvent;
import jakarta.enterprise.context.Dependent;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Dependent
public final class JpaOutboxRepository implements OutboxRepository {

    private static final String PENDING =
            "SELECT m FROM OutboxEntity m WHERE m.publishedAt IS NULL ORDER BY m.seqNo";

    private final EntityManager entityManager;
    private final Clock clock;

    @Inject
    public JpaOutboxRepository(EntityManager entityManager, Clock clock) {
        this.entityManager = Objects.requireNonNull(entityManager, "entityManager must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public void append(List<? extends DomainEvent> events) {
        Objects.requireNonNull(events, "events must not be null");
        Instant now = clock.instant();
        for (DomainEvent event : events) {
            entityManager.persist(OutboxEntity.pending(OrderEventJson.orderEvent(event), now));
            entityManager.flush();
        }
    }

    @Override
    public List<OutboxMessage> pending(int limit) {
        return entityManager.createQuery(PENDING, OutboxEntity.class)
                .setMaxResults(limit)
                .getResultStream()
                .map(OutboxEntity::toMessage)
                .toList();
    }
}
```

**InMemoryOutboxRepository** de aynı sözleşmeden geçiyor. Olayları saklamadan önce JSON'a çevirip geri okuyor. Böylece JSON'a çevrilemeyen bir olay bellekte çalışan testlerde de yakalanıyor. Sözleşme testleri **OutboxRepositoryContract** sınıfında. **InMemoryOutboxRepositoryTest**, **JpaOutboxRepositoryTest** *(H2)* ve **PostgresOutboxRepositoryTest** *(Testcontainers)* bu sınıftan türüyor. Bu dosyaların içeriğini incelemeyi unutmayalım.

### Publisher *(Yayıncı)* Değişiyor

Projelerimizdeki kullanım senaryoları *(use case)* olayları **DomainEventPublisher** arayüzü üzerinden yayınlıyordu. Hatta bu arayüzü Bölüm 11'de bir çıkış portu *(outbound port)* olarak da tanımlamıştık. Bu kararın faydasını şimdi daha iyi anlayabiliriz. **OrderService** sınıfında tek satır bile değişmiyor, sadece arayüzün implementasyonu değişiyor. Şimdi `application` paketine yeni publisher nesnesini ekleyerek devam edelim.

```java
package com.lectures.business.design.sales.application;

import com.lectures.business.design.sales.persistence.OutboxRepository;
import com.lectures.business.design.shared.kernel.DomainEvent;
import jakarta.enterprise.context.Dependent;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Objects;

@Dependent
public final class OutboxDomainEventPublisher implements DomainEventPublisher {

    private final OutboxRepository outbox;

    @Inject
    public OutboxDomainEventPublisher(OutboxRepository outbox) {
        this.outbox = Objects.requireNonNull(outbox, "outbox must not be null");
    }

    @Override
    public void publish(DomainEvent event) {
        outbox.append(List.of(Objects.requireNonNull(event, "event must not be null")));
    }

    @Override
    public void publishAll(List<? extends DomainEvent> events) {
        outbox.append(Objects.requireNonNull(events, "events must not be null"));
    }
}
```

> Eski yayıncı **CdiDomainEventPublisher** artık kullanılmayacağı için onu silebiliriz. İki implementasyon bir arada kalırsa **CDI *(Contexts and Dependency Injection)*** hangisini enjekte edeceğini bilemez *(ambiguous dependency)*.

**OrderService** sınıfının **change** metodunda `orders.save(order)` ve `events.publishAll(...)` çağrıları `@Transactional` bir metodun içinde çalışıyorlar. **JpaOrderRepository** ile **JpaOutboxRepository** nesneleri de aynı JTA transaction'ına katılan aynı **EntityManager** ile çalışıyor. Sipariş ve olaylar ya birlikte commit ediliyor ya da birlikte geri alınıyorlar.

### Mimari Kurallar

JSON-B'yi şimdiye kadar sadece `rest` paketi kullanıyor, `web_libraries_stay_in_rest` kuralı da bunu garanti ediyordu. Artık `persistence` paketi de işin içerisine girdi. Bu kuralın listesinden `jakarta.json..` paketini çıkarıp ayrı bir kural yazarsak daha doğru olur. Bunun için `ArchitectureTest` sınıfına yeni bir kural ekleyeceğiz.

```java
// ADR-0012 Transactional outbox
@ArchTest
static final ArchRule json_binding_stays_at_the_edges = noClasses()
        .that().resideOutsideOfPackages("..sales.rest..", "..sales.persistence..")
        .should().dependOnClassesThat().resideInAPackage("jakarta.json..");
```

`Domain` ve `application` paketleri halen JSON-B'yi tanımıyor. JSON, sistemin iki sınır noktasında *(HTTP ve veritabanı)* duruyor.

Bu arada `application_sees_only_repository_contracts` kuralının da güncellenmesi gerekiyor. Kural `application` paketinin `persistence` paketinden sadece arayüzleri görmesine izin veriyordu. **OutboxMessage** ise bir **record** ve ileride göndericinin onu da okuması gerekecek. Record'lar davranış taşımayan veri yapıları olduğu için kurala ekliyoruz.

```java
private static final DescribedPredicate<JavaClass> RECORDS = describe("records", JavaClass::isRecord);

@ArchTest
static final ArchRule application_sees_only_repository_contracts = noClasses()
        .that().resideInAPackage("..sales.application..")
        .should().dependOnClassesThat(resideInAPackage("..sales.persistence..").and(not(INTERFACES)).and(not(RECORDS)));
```

Geldiğimiz bu noktada testleri çalıştırıp durumu kontrol edelim.

```powershell
# src\week16-transactional-outbox klasöründe
mvn clean install
mvn -pl sales -am test "-Dtest=OrderEventJsonTest,InMemoryOutboxRepositoryTest,JpaOutboxRepositoryTest,PostgresOutboxRepositoryTest" "-Dsurefire.failIfNoSpecifiedTests=false"
```

![Week 16-01](./images/week_16_01.png)

### Payara Üzerinde Görelim

Payara'yı başlatalım. Açılışta Flyway yeni migration'ı uygulayacak ve log'da `sales schema at version 4` satırını göreceğiz. İkinci terminalde, önceki adımdaki gibi bildirim servisi kapalıyken bir siparişi onaylayıp kargolayalım.

```powershell
# src\week16-transactional-outbox klasöründe
$base = "http://localhost:8080/sales/api/orders"
$body = '{"customerId":"VINET","lines":[{"productId":11,"unitPrice":14.00,"quantity":1}]}'
$id = ($body | curl.exe -s -X POST $base -H "Content-Type: application/json" --data-binary "@-" | ConvertFrom-Json).orderId
curl.exe -s -X POST "$base/$id/confirm"
New-Item payara\notifier-down -ItemType File
curl.exe -s -X POST "$base/$id/ship"
Remove-Item payara\notifier-down

docker exec -it java-study-notes-postgres psql -U johndoe -d postgres -c "SELECT seq_no, aggregate_id, event_type, payload, attempts, published_at FROM outbox ORDER BY seq_no"
```

![Week 16-02](./images/week_16_02.png)

Bu sefer log tarafında **OrderActivityLog** satırı veya **WELD-000401** hatası *görmememiz* gerekiyor. Gözlemcilere olay gitmedi, çünkü artık olayları CDI'a kimse iletmiyor. Ama iki olay da siparişle birlikte veritabanında ve teslim edilmeyi bekliyor *(`published_at` boş)*. Bildirim servisi kapalıyken bile hiçbir şey kaybolmadı. Olayları buradan alıp gözlemcilere teslim etmek artık göndericinin işi olacak.

### Sipariş ve Olay Gerçekten Birlikte mi?

Atomikliği kanıtlamak için race condition oluşturacak [script](./tools/race-confirm-cancel.ps1)'ten faydalanabiliriz. Betik her sipariş için **confirm** ve **cancel** isteklerini aynı anda göndermeyi dener. İyimser kilitleme *(optimistic locking)* nedeniyle isteklerin bir kısmı 409 almalı ve buna bağlı olarak da transaction'ların geri alınması gerekiyor. Eğer outbox kaydı siparişle aynı transaction'da değilse, geri alınan isteklerin olaylarının da tabloda kalması gerekir. Bunu analiz etmek için betiği çalıştırmadan önce ve sonra outbox'taki satır sayısına bakabiliriz.

```powershell
docker exec -it java-study-notes-postgres psql -U johndoe -d postgres -c "SELECT COUNT(*) FROM outbox"
pwsh ..\..\tools\race-confirm-cancel.ps1
docker exec -it java-study-notes-postgres psql -U johndoe -d postgres -c "SELECT COUNT(*) FROM outbox"
```

![Week 16-03](./images/week_16_03.png)

Bizim denememizde 60 isteğin 31 tanesi `HTTP 200 Ok`, 29'u ise `HTTP 409` döndü ve outbox tablosuna tam 31 satır eklendi. Başarılı her istek için bir event oluştuğunu söyleyebiliriz. Diğer yandan geri alınan istekler için bir event oluşmadığını das gözlemleyebiliyoruz.

## Gönderici *(Publisher)*: Olayları Outbox Üzerinden Teslim Etmek

Sistemin transaction bazlı event'leri artık güvende ama onları yakalayıp değerlendirme bir mekanizma yok. Bu adımda outbox'ı dinleyerek düzenli aralıklarla kontrol eden ve bekleyen mesajları gözlemcilere *(observer)* teslim eden enstrümanı yazacağız. Bu enstrümanın üç sorumluluğu var.

1. Sıradaki mesajı almak ve başka bir göndericinin aynı mesajı aynı anda almasını engellemek.
2. Mesajı teslim etmek ve teslim edildi olarak işaretlemek.
3. Teslimat başarısız olursa mesajı kaybetmemek, bunu bir deneme olarak saymak ve bir süre bekleyip tekrar denemek.

### Repository'ye Yeni Sorumluluklar

Şimdi **OutboxRepository** sözleşmesine üç yeni metot daha ekleyelim.

```java
Optional<OutboxMessage> claimNext(Instant now);

void markPublished(UUID messageId, Instant now);

void markFailed(UUID messageId, String error, Instant nextAttemptAt);
```

**OutboxEntity** sınıfına da bu iki durumu işleyen metotları dahil edelim. *(Son hata mesajı kolona sığması için 500 karakterde kesiliyor)*

```java
void published(Instant now) {
    publishedAt = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
    lastError = null;
}

void failed(String error, Instant retryAt) {
    attempts++;
    lastError = error == null || error.length() <= 500 ? error : error.substring(0, 500);
    nextAttemptAt = OffsetDateTime.ofInstant(retryAt, ZoneOffset.UTC);
}
```

**JpaOutboxRepository** sınıfındaki **claimNext** metodu bu adımın belki de en önemli parçası. Bu metodun işleyeceği sorguyu native SQL formunda yazalım. *(JPQL ile değil)*

```java
private static final String CLAIM_NEXT = """
        SELECT * FROM outbox o
        WHERE o.published_at IS NULL
          AND o.next_attempt_at <= ?1
          AND NOT EXISTS (SELECT 1 FROM outbox earlier
                          WHERE earlier.aggregate_id = o.aggregate_id
                            AND earlier.published_at IS NULL
                            AND earlier.seq_no < o.seq_no)
        ORDER BY o.seq_no
        LIMIT 1
        FOR UPDATE SKIP LOCKED
        """;

@Override
public Optional<OutboxMessage> claimNext(Instant now) {
    List<?> rows = entityManager.createNativeQuery(CLAIM_NEXT, OutboxEntity.class)
            .setParameter(1, OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
            .getResultList();
    return rows.stream().findFirst().map(OutboxEntity.class::cast).map(OutboxEntity::toMessage);
}
```

Tabii SQL sorgusunda yapılan önemli işler var. Özellikle where koşulundaki kriterlerde mesajların seçilme mantığı gizli.

| | **Ne yapar?** |
| --- | --- |
| `published_at IS NULL` | Sadece teslim edilmemiş mesajları al. |
| `next_attempt_at <= ?1` | Bekleme süresi dolmuş mesajları al. Az önce başarısız olan bir mesaj hemen tekrar seçilmez. |
| `NOT EXISTS (...)` | Aynı siparişin daha eski ve henüz teslim edilmemiş bir mesajı varsa bu mesaj sırasını bekle. Bir siparişin **OrderConfirmed** olayı teslim edilemiyorsa **OrderShipped** olayı onu geçemez. Farklı siparişlerin mesajları ise birbirini beklemez. |
| `ORDER BY o.seq_no LIMIT 1` | En eski uygun mesajı al. |
| `FOR UPDATE` | Seçilen satırı transaction bitene kadar herhangi bir değişikliğe karşı kilitle. |
| `SKIP LOCKED` | Başka bir transaction'ın kilitlediği satırları beklemeden atla *(Uygulamanın iki örneği aynı anda çalışsa bile ikisi aynı mesajı almaz ve biri diğerini beklemez)* |

> Soru: Neden JPQL yerine native SQL kullanıyoruz?

**markPublished** ve **markFailed** metotları mesajı **find** ile bulup entity metotlarını çağırıyor. Mesaj aynı transaction içinde **claimNext** ile okunduğu için zaten persistence context'te duruyor. Değişiklikler commit sırasında JPA'nın değişiklik takibi ile yazılıyor.

### Teslimat: Mesaj Başına Bir Transaction

`application` paketine **OutboxDelivery** sınıfını ekleyerek yolculuğumuza devam edelim.

```java
package com.lectures.business.design.sales.application;

import com.lectures.business.design.sales.persistence.OutboxMessage;
import com.lectures.business.design.sales.persistence.OutboxRepository;
import com.lectures.business.design.shared.kernel.DomainEvent;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

@Dependent
public class OutboxDelivery {

    private static final System.Logger LOG = System.getLogger(OutboxDelivery.class.getName());

    static final Duration FIRST_RETRY = Duration.ofSeconds(2);
    static final Duration LONGEST_WAIT = Duration.ofMinutes(5);

    private final OutboxRepository outbox;
    private final Consumer<DomainEvent> observers;
    private final Clock clock;

    @Inject
    public OutboxDelivery(OutboxRepository outbox, Event<DomainEvent> events, Clock clock) {
        this(outbox, Objects.requireNonNull(events, "events must not be null")::fire, clock);
    }

    OutboxDelivery(OutboxRepository outbox, Consumer<DomainEvent> observers, Clock clock) {
        this.outbox = Objects.requireNonNull(outbox, "outbox must not be null");
        this.observers = Objects.requireNonNull(observers, "observers must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public boolean deliverNext() {
        Instant now = clock.instant();
        Optional<OutboxMessage> claimed = outbox.claimNext(now);
        if (claimed.isEmpty()) {
            return false;
        }
        OutboxMessage message = claimed.get();
        try {
            observers.accept(message.event());
            outbox.markPublished(message.messageId(), now);
        } catch (RuntimeException e) {
            int attempt = message.attempts() + 1;
            Instant retryAt = now.plus(waitAfter(attempt));
            outbox.markFailed(message.messageId(), e.getClass().getSimpleName() + ": " + e.getMessage(), retryAt);
            LOG.log(System.Logger.Level.WARNING, "{0} {1} failed on attempt {2}, next try at {3}: {4}",
                    message.eventType(), message.messageId(), attempt, retryAt, e.getMessage());
        }
        return true;
    }

    static Duration waitAfter(int attempt) {
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be at least 1");
        }
        Duration wait = FIRST_RETRY.multipliedBy(1L << Math.min(attempt - 1, 20));
        return wait.compareTo(LONGEST_WAIT) > 0 ? LONGEST_WAIT : wait;
    }
}
```

Bu sınıfla ilgili önemli noktaları aşağıdaki gibi özetleyebiliriz.

- **deliverNext** metodu her çağrıda yeni bir transaction açar *(`REQUIRES_NEW`)*. Mesajı kilitleme, gözlemcileri çalıştırma ve sonucu işaretleme aynı transaction içerisinde gerçekleşir. Bir mesajın başarısız olması diğer mesajları etkilemez.
- Gözlemciler CDI'ın **Event** nesnesi ile çağırılırlar. Senkron çalıştıkları için bir gözlemcinin fırlattığı exception doğrudan **fire** çağrısından çıkar. Bu exception'ı yakalayıp mesajı başarısız olarak işaretleyerek transaction'ı commit ediyoruz. Böylece deneme sayısı ve hata mesajı kalıcı oluyor.
- Bekleme süresi her başarısız denemede ikiye katlanıyor *(2, 4, 8, 16 saniye...)* ve toplamda 5 dakikada ile sınırlı olarak sabitleniyor. Bu yönteme **üstel geri çekilme** *(exponential backoff)* deniyor. Kapalı bir servisi saniyede bir rahatsız etmek yerine ona toparlanması için zaman tanıdığımızı düşünebiliriz.
- Sınıfın iki yapıcı metodu *(constructor)* var. CDI tarafı `@Inject` ile işaretli olanı kullanıyor. Paket seviyesindeki ikincisi ise gözlemcileri bir **Consumer** olarak alır. Birim testler CDI olmadan bu yapıcıyı kullanıyor.
- Sınıf `@Dependent` anotasyonu ile işaretli ve `final` değil. `@Transactional` interceptor'ı sınıfın bir alt sınıfını oluşturarak çalışıyor.

> Gözlemcilerden biri transaction'ı geri alınmak üzere işaretlerse *(rollback-only)*, örneğin bir JPA hatası nedeniyle, commit başarısız olur ve deneme sayısı da kaydedilmez. Mesaj kilidi bırakılır ve bir sonraki turda tekrar alınır. Bu durumda bekleme süresi uygulanmaz. Gözlemciler şu an veritabanına yazmadığı için bu duruma düşmüyoruz.

### Zamanlayıcı: Jakarta Concurrency 3.1

Bu çalışmada olayların teslimatı için basit bir zamanlayıcı kullanacağız. Bu amaçla kullanacağımız sınıf **OutboxDispatcher**.

```java
package com.lectures.business.design.sales.application;

import jakarta.enterprise.concurrent.Asynchronous;
import jakarta.enterprise.concurrent.Schedule;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Objects;

@ApplicationScoped
public class OutboxDispatcher {

    private static final System.Logger LOG = System.getLogger(OutboxDispatcher.class.getName());

    static final int BATCH_SIZE = 100;

    private final OutboxDelivery delivery;

    protected OutboxDispatcher() {
        this.delivery = null;
    }

    @Inject
    public OutboxDispatcher(OutboxDelivery delivery) {
        this.delivery = Objects.requireNonNull(delivery, "delivery must not be null");
    }

    @Asynchronous(runAt = @Schedule(cron = "*/5 * * * * *"))
    public void dispatchOnSchedule() {
        try {
            int handled = dispatchPending();
            if (handled > 0) {
                LOG.log(System.Logger.Level.INFO, "outbox: {0} message(s) handled", handled);
            }
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "outbox round stopped, will try again on the next round", e);
        }
    }

    public int dispatchPending() {
        int handled = 0;
        while (handled < BATCH_SIZE && delivery.deliverNext()) {
            handled++;
        }
        return handled;
    }
}
```

`@Asynchronous` anotasyonu ile işaretlenmiş dispatchOnSchedule metoduna dikkat edelim. `@Schedule(cron = "*/5 * * * * *")` tanımı metodu her 5 saniyede bir çalıştırma talimatını tanımlıyor. Buradaki cron ifadesi saniye alanıyla başlıyor *(saniye, dakika, saat, gün, ay, haftanın günü)*. Metot sıradan bir CDI bean'inde duruyor ve container'ın varsayılan **ManagedScheduledExecutorService** kaynağında çalışıyor.

Zamanlanmış bir asenkron metodun devreye girmesi için başlangıçta bir kez çağrılması gerekiyor. Metot çağrıldığı anda zamanlamayıcı başlıyor ve uygulama durana kadar devam ediyor. Bu çağrıyı açılışta, migration'lardan sonra **SalesStartup** sınıfında aşağıdaki gibi yapabiliriz.

```java
outboxDispatcher.dispatchOnSchedule();
LOG.log(System.Logger.Level.INFO, "outbox dispatcher scheduled");
```

**OutboxDispatcher** sınıfını constructor parametresi olarak **SalesStartup** sınıfına enjekte etmemiz gerektiğini de hatırlatalım. Çağrı CDI proxy'si üzerinden yapıldığı için `@Asynchronous` interceptor'ı devreye giriyor ve metot hemen geri dönüyor. *(Peki aynı metodu sınıfın içinden `this.dispatchOnSchedule()` şeklinde çağırsaydık ne olurdu? Bunu araştırın)*

**dispatchOnSchedule** metodundaki **catch** bloğu da bilinçli olarak eklediklerimiz arasında. Zamanlanmış bir metottan exception sızarsa zamanlamanın devam edip etmeyeceğine güvenmek istemeyiz. Sonuçta, bir turun başarısız olması bir sonraki turu engellememeli. Tur başına en fazla 100 mesaj işlenmesi için bir planlamamız mevcut. Kalanlar bir sonraki tura kalıyor ve bu sayede tek bir turun çok uzun sürmemesi garanti edilmeye çalışıyor. Elbette bu değer kesin bir sınır değil, ihtiyaca göre değiştirilebilir.

### Gözlemciler Artık Transaction İçinde

**OrderActivityLog** ve **ShipmentNotificationHandler** sınıflarındaki `@Observes(during = TransactionPhase.AFTER_SUCCESS)` ifadelerini daha sade `@Observes` anotasyonu ile değiştirebiliriz. Daha önceki bölümlerde gözlemcilerin commit'i beklemesini istiyorduk, çünkü olay kullanım senaryosunun transaction'ında yayınlanıyordu. Artık olayı teslimatın transaction'ı yayınlıyor. Gözlemcinin hatası bu transaction'ın içinde yakalanmalı ki mesaj başarısız olarak işaretlenebilsin. `AFTER_SUCCESS` gözlemcisi commit'ten sonra çalışacağı için hatası sessizce kaybolur ve mesaj teslim edildi sayılırdı. Bu bölümün başında yaşadığımız sorunun aynısı diyebiliriz ancak deneyip görmekte yarar var.

Yapılan bu stratejik hamleler [ADR-0010](./docs/adr/ADR-0010.md)'un 5. maddesini değiştirmemize neden olacak. Bu yüzden **ArchitectureTest** sınıfındaki `domain_event_observers_wait_for_commit` kuralını kaldırıp yerine iki kural ekleyelim. Özel koşulu da aşamayı parametre alacak şekilde değiştirelim.

```java
@ArchTest
static final ArchRule domain_event_observers_run_inside_delivery = methods()
        .that().areDeclaredInClassesThat().resideInAPackage("..sales..")
        .should(observeDomainEventsOnlyDuring(TransactionPhase.IN_PROGRESS));

@ArchTest
static final ArchRule only_outbox_delivery_fires_domain_events = noClasses()
        .that().doNotHaveSimpleName("OutboxDelivery")
        .should().dependOnClassesThat().belongToAnyOf(Event.class);

private static ArchCondition<JavaMethod> observeDomainEventsOnlyDuring(TransactionPhase phase) {
    return new ArchCondition<>("observe domain events only during " + phase) {
        @Override
        public void check(JavaMethod method, ConditionEvents events) {
            for (JavaParameter parameter : method.getParameters()) {
                parameter.tryGetAnnotationOfType(Observes.class)
                        .filter(observes -> parameter.getRawType().isAssignableTo(DomainEvent.class))
                        .filter(observes -> observes.during() != phase)
                        .ifPresent(observes -> events.add(SimpleConditionEvent.violated(method,
                        method.getFullName() + " observes " + parameter.getRawType().getSimpleName()
                        + " during " + observes.during())));
            }
        }
    };
}
```

İkinci kural önemli. Bir sınıf **Event** nesnesini enjekte edip olayları doğrudan CDI'a yayınlarsa outbox tamamen devre dışı kalabilir ve kod yine de çalışır. Bunu ikinci kural ile yakalamaya çalışıyoruz.

### Testler ve H2'nin Sürprizi

Sözleşme testlerine üç test ekledik. **claimNext** en eski uygun mesajı veriyor, başarısız bir mesaj bekleme süresi dolana kadar seçilmiyor ve aynı siparişin daha yeni bir mesajı eskisini geçemiyor. Testlerin zamanı kontrol edebilmesi için **JpaOutboxRepository** artık sabit bir saatle *(`Clock.fixed(T0, ZoneOffset.UTC)`)* oluşturuluyor. **OutboxDeliveryTest** ise teslimatı, hata sonrası beklemeyi ve bekleme sürelerinin hesabını in-memory outbox ile doğruluyor.

Eklenen üç test **OutboxRepositoryContract** sınıfında duruyor. Bu yüzden **InMemory**, **H2** ve **PostgreSQL** implementasyonlarının üçü de bu testlerden geçmek zorunda. Testlerde kullanılan `T0` sabiti sınıfın başında `Instant.parse("2026-12-07T09:00:00Z")` olarak tanımlı. **confirmed**, **cancelled** ve **orderOf** ise testleri kısaltan küçük yardımcı metotlar.

```java
@Test
@DisplayName("claimNext hands out the oldest due message and nothing when the outbox is drained")
void claimOldest() {
    outbox.append(List.of(confirmed(10248), confirmed(10249)));

    assertThat(outbox.claimNext(T0)).map(OutboxRepositoryContract::orderOf).contains(10248);

    outbox.markPublished(outbox.claimNext(T0).orElseThrow().messageId(), T0);
    assertThat(outbox.claimNext(T0)).map(OutboxRepositoryContract::orderOf).contains(10249);
    outbox.markPublished(outbox.claimNext(T0).orElseThrow().messageId(), T0);

    assertThat(outbox.claimNext(T0)).isEmpty();
    assertThat(outbox.pending(10)).isEmpty();
}

@Test
@DisplayName("a failed message waits until its next attempt and counts the attempt")
void failedMessageWaits() {
    outbox.append(List.of(confirmed(10248)));
    UUID id = outbox.claimNext(T0).orElseThrow().messageId();

    outbox.markFailed(id, "IllegalStateException: notification service is unavailable", T0.plusSeconds(2));

    assertThat(outbox.claimNext(T0.plusSeconds(1))).isEmpty();
    assertThat(outbox.claimNext(T0.plusSeconds(2)))
            .hasValueSatisfying(message -> assertThat(message.attempts()).isEqualTo(1));
}

@Test
@DisplayName("a later event of the same order waits behind an earlier one, other orders do not")
void orderIsKeptPerAggregate() {
    outbox.append(List.of(confirmed(10248)));
    outbox.append(List.of(cancelled(10248)));
    outbox.append(List.of(confirmed(10249)));
    UUID first = outbox.claimNext(T0).orElseThrow().messageId();
    outbox.markFailed(first, "down", T0.plusSeconds(60));

    assertThat(outbox.claimNext(T0)).map(OutboxRepositoryContract::orderOf).contains(10249);
}

protected static OrderConfirmed confirmed(int orderId) {
    return new OrderConfirmed(OrderId.of(orderId), CustomerId.of("VINET"), Money.tl("14.00"));
}

protected static OrderCancelled cancelled(int orderId) {
    return new OrderCancelled(OrderId.of(orderId), CustomerId.of("VINET"), OrderStatus.CONFIRMED);
}

protected static int orderOf(OutboxMessage message) {
    return ((OrderEvent) message.event()).orderId().value();
}
```

Buradaki testleri özetleyecek olursak:

| **Test** | **Neyi doğrular?** |
| --- | --- |
| **claimOldest** | **claimNext** en eski mesajı veriyor. Teslim edildi olarak işaretlenen mesaj bir daha verilmiyor. Outbox boşalınca **claimNext** boş bir **Optional** dönüyor. |
| **failedMessageWaits** | Başarısız olarak işaretlenen bir mesaj, bekleme süresi dolmadan *(`T0 + 1 saniye`)* verilmiyor. Süre dolunca *(`T0 + 2 saniye`)* tekrar veriliyor ve deneme sayısı `1` oluyor. |
| **orderIsKeptPerAggregate** | 10248'in ilk mesajı başarısız oldu ve 60 saniye bekleyecek. 10248'in ikinci mesajı *(iptal)* onu geçemiyor. 10249'un mesajı ise beklemiyor ve sıradaki mesaj olarak veriliyor. |

Testler zamanı **claimNext** ve **markFailed** metotlarına parametre olarak veriyor. Hiçbir test `Thread.sleep` ile gerçekten beklemiyor ve sonuç makinenin hızına bağlı değil.

#### İki Gönderici Aynı Anda Çalışırsa Ne Olur?

Buraya kadarki testler tek bir göndericiyi sınamak üzerineydi. **claimNext** sorgusundaki `FOR UPDATE SKIP LOCKED` ifadesi ise başka bir durum için konuldu. Uygulamanın birden fazla örneği *(örneğin iki Payara)* aynı outbox tablosunu aynı anda okursa ne olacak? Burada başlıca iki beklentiden söz etmek mümkün;

- İki gönderici aynı mesajı almamalı. Aksi halde aynı bildirim iki kez gönderilecektir.
- Gönderici kilitli bir mesaj gördüğünde beklememeli, onu atlayıp sıradaki uygun mesaja geçmeli. Aksi halde göndericiler sırayla çalışır ve ikinci örneğin bir faydası olmaz.

Bunu sınamak için iki transaction'ın aynı anda açık olması gerekiyor. İşte bu amaçla **PostgresOutboxRepositoryTest** sınıfına aşağıdaki testi ekleyelim.

```java
@Test
@DisplayName("two dispatchers never hold the same message, nor two messages of the same order")
void claimsSkipLockedRows() {
    DataSource database = emptyDatabase();
    JpaUnit first = JpaUnit.on(database);
    JpaUnit second = JpaUnit.on(database);
    first.transactional(OutboxRepository.class, new JpaOutboxRepository(first.entityManager(), CLOCK))
            .append(List.of(confirmed(10248), cancelled(10248), confirmed(10249)));

    EntityManager one = first.entityManager();
    EntityManager two = second.entityManager();
    one.getTransaction().begin();
    two.getTransaction().begin();
    try {
        Optional<OutboxMessage> claimedByOne = new JpaOutboxRepository(one, CLOCK).claimNext(T0);
        Optional<OutboxMessage> claimedByTwo = new JpaOutboxRepository(two, CLOCK).claimNext(T0);

        assertThat(claimedByOne).map(OutboxRepositoryContract::orderOf).contains(10248);
        assertThat(claimedByTwo).map(OutboxRepositoryContract::orderOf).contains(10249);
    } finally {
        one.getTransaction().rollback();
        two.getTransaction().rollback();
    }
}
```

İki **JpaUnit** aynı veritabanına bağlanan iki ayrı **EntityManager** demek. Uygulamanın iki örneğini bu şekilde taklit ediyoruz. Outbox tablosunda 10248 numaralı siparişin iki mesajı ve 10249 numaralı siparişin bir mesajı var. İki transaction da **try** bloğu boyunca açık kalıyor.

| **Transaction** | **Alması gereken** | **Neden?** |
| --- | --- | --- |
| 1nci transaction | 10248'in ilk mesajı | En eski uygun mesaj. Artık bu transaction'ın kilidi altında. |
| 2nci transaction | 10249'un mesajı | 10248'in ilk mesajı kilitli olduğu için atlanıyor. 10248'in ikinci mesajı, aynı siparişin daha eski bir mesajı henüz teslim edilmediği için sırasını bekliyor. |

**finally** bloğu iki transaction'ı da geri alıyor ve kilitleri bırakıyor.

#### Neden Sadece PostgreSQL'de?

Aynı testi H2 ile çalışan **JpaOutboxRepositoryTest** sınıfında da deneyelim ama öncesinde dosyanın bir yedeğini alalım.Denemeden sonra dosyayı bu yedekle eski haline döndüreceğiz.

```powershell
# src\week16-transactional-outbox klasöründe
$test = "sales\src\test\java\com\lectures\business\design\sales\persistence\JpaOutboxRepositoryTest.java"
Copy-Item $test "$env:TEMP\JpaOutboxRepositoryTest.java.bak"
```

Dosyanın içeriğini geçici olarak aşağıdaki gibi değiştirelim. Test, **PostgresOutboxRepositoryTest** sınıfındaki testin aynısı. Tek fark veritabanının `TestDatabases.h2()` ile oluşturulması.

```java
package com.lectures.business.design.sales.persistence;

import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class JpaOutboxRepositoryTest extends OutboxRepositoryContract {

    private static final Clock CLOCK = Clock.fixed(T0, ZoneOffset.UTC);

    @Override
    protected OutboxRepository createOutbox() {
        JpaUnit unit = JpaUnit.on(TestDatabases.h2());
        return unit.transactional(OutboxRepository.class, new JpaOutboxRepository(unit.entityManager(), CLOCK));
    }

    @Test
    void claimsSkipLockedRowsOnH2() {
        DataSource database = TestDatabases.h2();
        JpaUnit first = JpaUnit.on(database);
        JpaUnit second = JpaUnit.on(database);
        first.transactional(OutboxRepository.class, new JpaOutboxRepository(first.entityManager(), CLOCK))
                .append(List.of(confirmed(10248), cancelled(10248), confirmed(10249)));

        EntityManager one = first.entityManager();
        EntityManager two = second.entityManager();
        one.getTransaction().begin();
        two.getTransaction().begin();
        try {
            Optional<OutboxMessage> claimedByOne = new JpaOutboxRepository(one, CLOCK).claimNext(T0);
            Optional<OutboxMessage> claimedByTwo = new JpaOutboxRepository(two, CLOCK).claimNext(T0);

            assertThat(claimedByOne).map(OutboxRepositoryContract::orderOf).contains(10248);
            assertThat(claimedByTwo).map(OutboxRepositoryContract::orderOf).contains(10249);
        } finally {
            one.getTransaction().rollback();
            two.getTransaction().rollback();
        }
    }
}
```

Şimdi sadece bu test sınıfını çalıştıralım.

```powershell
mvn -pl sales -am test "-Dtest=JpaOutboxRepositoryTest" "-Dsurefire.failIfNoSpecifiedTests=false"
```

Sözleşmeden gelen 7 test geçecek, `claimsSkipLockedRowsOnH2` ise kırılacak.

![Broken H2 test](./images/week_16_04.png)

Hata 39. satırdaki ikinci **assertThat** çağrısından geliyor. Birinci transaction 10248'i almış, ikinci transaction ise 10249'u alması gerekirken boş dönmüş. Durumu anladığımızı düşünüyorum. Şimdi dosyayı eski haline döndürelim ve sınıfın tekrar geçtiğini görelim.

```powershell
Copy-Item "$env:TEMP\JpaOutboxRepositoryTest.java.bak" $test -Force
mvn -pl sales -am test "-Dtest=JpaOutboxRepositoryTest" "-Dsurefire.failIfNoSpecifiedTests=false"
```

Bu sefer `Tests run: 7, Failures: 0` görmemiz gerekiyor.

![H2 succeded test](./images/week_16_05.png)

#### Testleri Çalıştıralım

Bölümdeki testleri Docker ortamı ayaktayken çalıştırmakta yarar var.

```powershell
# src\week16-transactional-outbox klasöründe
mvn clean install
mvn -pl sales -am test "-Dtest=*OutboxRepositoryTest,OutboxDeliveryTest" "-Dsurefire.failIfNoSpecifiedTests=false"
```

![Postgres test completed](./images/week_16_06.png)

**PostgresOutboxRepositoryTest** testlerine özellikle dikkat edelim. Docker çalışmıyorsa bu sınıfın testleri hata vermez, atlanır *(skipped)*. Bu durumda `SKIP LOCKED` davranışı hiç doğrulanmamış olur ve testlerin geçmesi bizi yanıltır.

Docker çalışırken ki durum;

![Docker is up and tests are correct](./images/week_16_07.png)

Docker ortamını durduruğumuzda ise testlerin atlandığını görmeliyiz.

![Docker is down and tests are skipped](./images/week_16_08.png)

#### İsteğe Bağlı: psql ile Gözlemlemek

Aynı davranışı Java olmadan, PostgreSQL'e iki ayrı oturumla bağlanarak da görebiliriz. Bunu denerken gerçek outbox tablosunu kirletmeyelim. Yeni ve geçici bir tablo oluşturalım.

```powershell
docker exec -it java-study-notes-postgres psql -U johndoe -d postgres -c "CREATE TABLE demo_queue (id INT PRIMARY KEY, order_id INT NOT NULL, delivered BOOLEAN NOT NULL DEFAULT FALSE); INSERT INTO demo_queue (id, order_id) VALUES (1, 10248), (2, 10248), (3, 10249);"
```

İki ayrı terminal açıp ikisinde de **psql** oturumu başlatalım.

```powershell
docker exec -it java-study-notes-postgres psql -U johndoe -d postgres
```

Önce birinci, sonra ikinci terminalde aşağıdaki komutları çalıştıralım. Sorgu **claimNext** sorgusunun sadeleştirilmiş hali. `BEGIN` ile başlattığımız transaction'ları şimdilik kapatmıyoruz.

```sql
BEGIN;
SELECT * FROM demo_queue q
WHERE NOT q.delivered
  AND NOT EXISTS (SELECT 1 FROM demo_queue e WHERE e.order_id = q.order_id AND NOT e.delivered AND e.id < q.id)
ORDER BY q.id LIMIT 1
FOR UPDATE SKIP LOCKED;
```

Birinci terminal 1 numaralı satırı *(10248)*, ikinci terminal 3 numaralı satırı *(10249)* döndürmeli. Testteki iki transaction davranışının aynısı olduğunu yorumlamaya çalışalım.

![Postgresql test](./images/week_16_09.png)

Denemeyi bitirince iki terminalde de `ROLLBACK;` ve `\q` yazıp geçici tabloyu silelim.

```powershell
docker exec -it java-study-notes-postgres psql -U johndoe -d postgres -c "DROP TABLE demo_queue"
```

### Payara Üzerinde: Kaybolmayan Bildirim

Yukarıda yapmış olduğumuz denemeler sonrası payara başlatıp açılış loglarını incelemekte yarar var. Özellikle `outbox dispatcher scheduled` satırının hemen ardından gelen ifadeler incelemeye değer.

```powershell
# src\week16-transactional-outbox klasöründe
mvn clean install
java -jar C:\payara-micro\payara-micro-7.2026.8.jar --nocluster --systemProperties payara\local.properties --deploy app\target\sales.war
```

![After outbox dispatcher scheduled](./images/week_16_10.png)

Şu ana kadarki denemeler sırasında kuyruğa giren siparişlere ait bildirimlerin gittiğini görebiliriz. Event'ler o zamandan beri outbox tablosunda bekliyordu. Race Condition testleri sırasında kullandığım betik tarafından üretilen olayların da aynı turda teslim edildiğini gözlemleyebiliriz.

Şimdi bölümün başındaki denemeyi tekrar etmekte fayda var. Sipariş oluşturup onaylayalım, bildirim servisini kapatıp siparişi kargolayalım. Bu sefer servisi hemen açmayalım.

```powershell
# src\week16-transactional-outbox klasöründe
$base = "http://localhost:8080/sales/api/orders"
$body = '{"customerId":"VINET","lines":[{"productId":11,"unitPrice":14.00,"quantity":1}]}'
$id = ($body | curl.exe -s -X POST $base -H "Content-Type: application/json" --data-binary "@-" | ConvertFrom-Json).orderId
curl.exe -s -X POST "$base/$id/confirm"
New-Item payara\notifier-down -ItemType File
curl.exe -s -X POST "$base/$id/ship"
```

Yaklaşık yarım dakika bekleyip outbox'a bakalım.

```powershell
docker exec -it java-study-notes-postgres psql -U johndoe -d postgres -c "SELECT seq_no, event_type, attempts, next_attempt_at, published_at, last_error FROM outbox WHERE aggregate_id = '$id' ORDER BY seq_no"
```

![Investigate outbox result 1](./images/week_16_11.png)

**OrderConfirmed** olayı hemen teslim edilirken **OrderShipped** olayı birkaç kez denendi ve halen daha bekliyor. Şimdi servisi açalım ve bir süre sonra tekrar bakalım.

```powershell
Remove-Item payara\notifier-down
```

Denemeler sırasındaki bekleme süresine göre outbox tablosundaki `next_attempt_at` zamanları belirli bir düzeni takip ediyor. Her başarısız denemeden sonra bekleme süresi iki katına çıkıyor ve gönderici belirli aralıklarla çalıştığı için denemeler bu sürelerden sonraki ilk tura denk geliyor. Dolayısıyla uzun süre beklemiş olabilirsiniz ama sonuçta aşağıdaki ekran görüntüsünde olduğu gibi kalan mesakın da iletildiğini görmeliyiz. Özellikle `published_at` alanının dolu olması gerekiyor.

![Investigate outbox result 2](./images/week_16_12.png)

> Log'daki `next try at` zamanları UTC *(`Z`)*, Payara'nın satır zamanları ise yerel saat *(+03:00)* türünden. Bu yüzden arada 3 saatlik fark var.

Bu arada loglarda başka bir sorun daha gözlemlenebilir. `... shipped on 2026-12-07` satırının defalarca yazıldığını fark edebiliriz. Aynı olayın iki gözlemcisi var. **OrderActivityLog** her denemede başarılı olurken **ShipmentNotificationHandler** ise birkaç sefer üst üste başarısız oldu. Mesaj bir bütün olarak tekrar denendiği için başarılı olan gözlemci de her seferinde tekrar çalışmış görünüyor. Outbox, *"en az bir kez"* *(at-least-once)* teslimat garantisi verirken, *"tam olarak bir kez"* *(exactly-once)* şeklinde bir garanti vermiyor. Bir log satırının tekrar yazılması okunurluğu zorlaştırması ve log tablosunu şişirmesi dışında zararsız diyebiliriz lakin müşteriye iki kez SMS gönderilmesi ya da bir faturanın iki kez kesilmesi ciddi sonuçlara neden olurdu. Bir sonraki adımda alıcıları bu duruma karşı korunacak şekilde **idempotent** hale getirmenin yolunu ele alacağız.

## Aynı Olayı İki Kez Almak: İdempotent Alıcılar

*"Tam olarak bir kez"* *(exactly-once)* teslimat, veritabanı ile dış dünya arasında dağıtık bir transaction düzeneği olmadan mümkün değil. Bunun yerine alıcıları aynı mesajı ikinci kez aldıklarında bunu tanıyacak ve hiçbir şey yapmayacak şekilde geliştirebiliriz. Bu davranış **idempotency** olarak adlandırılmakta. İdempotent bir işlem kaç kez çalıştırılırsa çalıştırılsın sonucu sadece bir kez çalıştırılmış gibidir. Bunun için iki şeye ihtiyacımız var.

1. Her olayın değişmeyen bir kimliği olmalı. Alıcı *"bu olayı daha önce gördüm mü?"* sorusunu ancak böyle sorabilir.
2. Her alıcı işlediği olayları bir yere not etmeli.

### Olay Kimliği

Şu ana kadar domain olaylarımızın bir kimliği yoktu. Outbox'taki `message_id` kolonu ise outbox'a yazılırken üretiliyordu ve gözlemciler bu değeri görmüyordu. Olaylara kimlik vermek yaygın kullanılan yaklaşımlardan birisi. Örneğin olayları sistemler arasında taşımak için kullanılan **CloudEvents** spesifikasyonunda `id` alanı zorunlu. Kimlik, olayın oluştuğu anda verilmeli ve olay nereye giderse gitsin onunla birlikte taşınmalı. Bu nedenle **DomainEvent** arayüzüne bir `eventId` alanı eklemeliyiz.

```java
public interface DomainEvent {

    UUID eventId();
}
```

Üç olay record'u da birer **eventId** bileşeni alacak şekilde değiştirilmeli. **OrderConfirmed** sınıfı aşağıdaki gibi değiştirilebilir. Diğerlerini de benzer şekilde değiştirmemiz yeterli olacaktır.

```java
public record OrderConfirmed(UUID eventId, OrderId orderId, CustomerId customerId, Money total) implements OrderEvent {

    public OrderConfirmed {
        Objects.requireNonNull(eventId, "eventId must not be null");
    }

    public OrderConfirmed(OrderId orderId, CustomerId customerId, Money total) {
        this(UUID.randomUUID(), orderId, customerId, total);
    }
}
```

İkinci constructor yeni ve rastgele bir kimlik üretiyor. **Order** sınıfı olayları bu constructor ile oluşturduğu için aggregate'te tek satır değişmeyecektir. Varsayılan yapıcı metod ise kimliği hazır olan olayı yeniden oluşturmak için kullanılıyor *(outbox'tan okurken ya da testlerde)*. Bu arada Domain halen daha hiçbir framework'ü tanımıyor ki bu en baştan koyduğumu kurallardan birisiydi *(`java.util.UUID` JDK'nın bir parçası)*.

Olay kimliği kullanmanın iki sonucu var.

- Outbox'taki `message_id` artık olayın kimliği görevini üstleniyor *(`entity.messageId = event.eventId()`)*. Bir başka deyişle outbox mesajı ile event aynı şeyi ifade ediyor.
- **OrderEventJson** sınıfındaki record'lar `eventId` alanını da taşıyor. Olayı JSON'dan okurken kimliği payload'dan değil `message_id` kolonundan alıyoruz *(`fromJson(UUID eventId, String eventType, String json)`)*. Bu bölümün önceki adımlarında yazılan mesajların JSON'unda `eventId` yoktu. Kimliği kolondan aldığımız için bu eski mesajlar da okunabilirler. **OrderEventJsonTest** sınıfındaki `olderFormatWithoutEventId` testi bunu sabitliyor. JSON'un bir sözleşme olduğunu söylerken kastettiğimiz tam olarak buydu. Format değişirken tabloda bekleyen eski mesajları unutmamamız gerekiyor.

Olay kimliğinin eklenmesi bazı testleri de etkileyecektir. Örneğin **OrderEventsTest** olayları eşitlik operatörü ile karşılaştırıyordu. Her olayın kimliği rastgele olduğu için karşılaştırmayı kimlik dışındaki alanlarla yapmamız gerekecek. Ayrıca her olayın kendine ait bir kimliği olduğunu doğrulayan `eventsHaveTheirOwnIds` testini de eklemekte yarar var.

```java
@Test
@DisplayName("every event carries an identity of its own")
void eventsHaveTheirOwnIds() {
    Order order = draft();
    order.confirm();
    order.ship(LocalDate.of(1996, 7, 16));

    assertThat(order.pullEvents()).extracting(OrderEvent::eventId).doesNotContainNull().doesNotHaveDuplicates();
}
```

### İşlenen Mesajların Kayıt Altına Alınması

İşlenen mesajları tutmak için yeni bir tabloya ihtiyacım var. Pek tabii bunun için de yeni bir migration versiyonu. `db/migration/sales` klasörüne beşinci migration dosyasını da aşağıdaki içerikle ekleyelim (`V5__create_processed_messages.sql`)

```sql
CREATE TABLE processed_messages (
    message_id    UUID                      NOT NULL,
    receiver      VARCHAR(60)               NOT NULL,
    processed_at  TIMESTAMP WITH TIME ZONE  NOT NULL,
    CONSTRAINT pk_processed_messages PRIMARY KEY (message_id, receiver)
);
```

Birincil anahtar mesaj kimliği ve alıcı adından oluşuyor. Aynı mesajı her alıcı ayrı ayrı işliyor. **OrderActivityLog** bir mesajı işlemiş olabilir ama diğer yandan **ShipmentNotificationHandler** henüz işlememiş olabilir. *(Bu yaklaşım literatürde **Idempotent Consumer** ya da **Inbox** deseni olarak da geçer, araştıralım)*

Repository sözleşmemiz sadece iki metottan oluşuyor.

```java
public interface ProcessedMessageRepository {

    boolean isProcessed(UUID messageId, String receiver);

    void markProcessed(UUID messageId, String receiver, Instant now);
}
```

**JpaProcessedMessageRepository** iki kolonlu anahtar için `@EmbeddedId` ile işaretli bir **ProcessedMessageKey** sınıfı ve **ProcessedMessageEntity** entity'sini kullanıyor.

Öncek **ProcessedMessageKey** sınıfı ile başlayalım.

```java
package com.lectures.business.design.sales.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Embeddable
public class ProcessedMessageKey implements Serializable {

    @Column(name = "message_id", nullable = false)
    private UUID messageId;

    @Column(name = "receiver", nullable = false, length = 60)
    private String receiver;

    protected ProcessedMessageKey() {
    }

    ProcessedMessageKey(UUID messageId, String receiver) {
        this.messageId = Objects.requireNonNull(messageId, "messageId must not be null");
        this.receiver = Objects.requireNonNull(receiver, "receiver must not be null");
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ProcessedMessageKey key
                && messageId.equals(key.messageId) && receiver.equals(key.receiver);
    }

    @Override
    public int hashCode() {
        return Objects.hash(messageId, receiver);
    }
}
```

ve **ProcessedMessageEntity** ile devam edelim.

```java
package com.lectures.business.design.sales.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@Entity
@Table(name = "processed_messages")
public class ProcessedMessageEntity {

    @EmbeddedId
    private ProcessedMessageKey key;

    @Column(name = "processed_at", nullable = false)
    private OffsetDateTime processedAt;

    protected ProcessedMessageEntity() {
    }

    ProcessedMessageEntity(ProcessedMessageKey key, Instant now) {
        this.key = key;
        this.processedAt = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
    }
}
```

Yeni iki sınıfı `persistence.xml` dosyasına eklemeyi unutmayalım. **JpaProcessedMessageRepository** sınıfı bu iki entity ile çalışıyor. Aşağıda içeriğini bulabilirsiniz.

```java
package com.lectures.business.design.sales.persistence;

import jakarta.enterprise.context.Dependent;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Dependent
public final class JpaProcessedMessageRepository implements ProcessedMessageRepository {

    private final EntityManager entityManager;

    @Inject
    public JpaProcessedMessageRepository(EntityManager entityManager) {
        this.entityManager = Objects.requireNonNull(entityManager, "entityManager must not be null");
    }

    @Override
    public boolean isProcessed(UUID messageId, String receiver) {
        return entityManager.find(ProcessedMessageEntity.class, new ProcessedMessageKey(messageId, receiver)) != null;
    }

    @Override
    public void markProcessed(UUID messageId, String receiver, Instant now) {
        entityManager.persist(new ProcessedMessageEntity(new ProcessedMessageKey(messageId, receiver), now));
        entityManager.flush();
    }
}
```

Aynı alıcı aynı mesajı ikinci kez kaydetmeye çalışırsa birincil anahtar bunu reddedecektir. **ProcessedMessageRepositoryContract** sınıfındaki üç test **InMemory**, **H2** ve **PostgreSQL** üzerinde bu davranışı doğruluyacaktır.

### Bir Kez Çalıştır

Her gözlemcinin aynı kontrolü tekrar tekrar yazmaması için `application` paketine küçük bir yardımcı sınıf ekleyebiliriz.

```java
package com.lectures.business.design.sales.application;

import com.lectures.business.design.sales.persistence.ProcessedMessageRepository;
import com.lectures.business.design.shared.kernel.DomainEvent;
import jakarta.enterprise.context.Dependent;
import jakarta.inject.Inject;
import java.time.Clock;
import java.util.Objects;

@Dependent
public final class IdempotentReceiver {

    private static final System.Logger LOG = System.getLogger(IdempotentReceiver.class.getName());

    private final ProcessedMessageRepository processed;
    private final Clock clock;

    @Inject
    public IdempotentReceiver(ProcessedMessageRepository processed, Clock clock) {
        this.processed = Objects.requireNonNull(processed, "processed must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public void once(DomainEvent event, String receiver, Runnable action) {
        Objects.requireNonNull(event, "event must not be null");
        Objects.requireNonNull(receiver, "receiver must not be null");
        Objects.requireNonNull(action, "action must not be null");
        if (processed.isProcessed(event.eventId(), receiver)) {
            LOG.log(System.Logger.Level.INFO, "{0} already handled {1}, skipped", receiver, event.eventId());
            return;
        }
        action.run();
        processed.markProcessed(event.eventId(), receiver, clock.instant());
    }
}
```

**once** metodundaki sıralama önemlidir. Önce kontrol ediyor, sonra işi yapıyor, en son olarak da kaydediyor. Şu soruyu da düşünelim; Kaydetme operasyonunu işten önce yapsaydık ve iş başarısız olsaydı ne olurdu? **OutboxDelivery** hatayı yakalayıp mesajı başarısız olarak işaretliyor ve transaction'ı commit ediyor. İşten önce yapılmış kayıt da bu commit ile kalıcı olurdu. Bir sonraki denemede alıcı mesajı *işlenmiş* sanar ve bildirim hiç gönderilmezdi. Kaydı işten sonra yaptığımız için iş başarısız olursa kayıt hiç oluşmuyor ve mesaj bir sonraki denemede bu alıcı için tekrar çalışıyor.

Gözlemciler artık işlerini **once** fonksiyonu üzerinden yapıyor. Buna göre **ShipmentNotificationHandler** sınıfını aşağıdaki gibi değiştirmeliyiz.

```java
package com.lectures.business.design.sales.application;

import com.lectures.business.design.sales.domain.OrderShipped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.util.Objects;
import java.util.function.Consumer;

@Dependent
public final class ShipmentNotificationHandler implements Consumer<OrderShipped> {

    static final String RECEIVER = "shipment-notification";

    private final CustomerNotifier notifier;
    private final IdempotentReceiver receiver;

    @Inject
    public ShipmentNotificationHandler(CustomerNotifier notifier, IdempotentReceiver receiver) {
        this.notifier = Objects.requireNonNull(notifier, "notifier must not be null");
        this.receiver = Objects.requireNonNull(receiver, "receiver must not be null");
    }

    @Override
    public void accept(@Observes OrderShipped event) {
        receiver.once(event, RECEIVER, () -> notifier.notify(event.customerId().value(),
                "Order " + event.orderId() + " shipped on " + event.shippedDate()
                + " to " + event.destination().city()));
    }
}
```

**OrderActivityLog** de aynı şekilde `"order-activity-log"` adıyla **IdempotentReceiver** kullanarak güncellenmeli.

Pek tabii bu kuralı da korumak yerinde olacaktır. Zira bir gün sisteme yeni bir gözlemci eklendiğinde bu adımı unutmak çok kolay olacaktır. **ArchitectureTest** sınıfına domain olaylarını gözlemleyen her sınıfın **IdempotentReceiver** kullanmasını isteyen bir kural ekleyerek bir garanti sağlayabiliriz.

```java
private static final DescribedPredicate<JavaClass> OBSERVE_DOMAIN_EVENTS = describe("observe domain events",
        type -> type.getMethods().stream()
                .flatMap(method -> method.getParameters().stream())
                .anyMatch(parameter -> parameter.isAnnotatedWith(Observes.class)
                        && parameter.getRawType().isAssignableTo(DomainEvent.class)));

@ArchTest
static final ArchRule domain_event_observers_are_idempotent = classes()
        .that(OBSERVE_DOMAIN_EVENTS)
        .should().dependOnClassesThat().haveSimpleName("IdempotentReceiver");
```

**OutboxDeliveryTest** sınıfına eklediğimiz `retryRepeatsOnlyTheFailedReceiver` testi ise bütün parçaları bir arada sınar. 

```java
@Test
@DisplayName("a retried message does not repeat what already succeeded")
void retryRepeatsOnlyTheFailedReceiver() {
    IdempotentReceiver receiver = new IdempotentReceiver(new InMemoryProcessedMessageRepository(),
            Clock.fixed(T0, ZoneOffset.UTC));
    List<String> log = new ArrayList<>();
    List<String> notifications = new ArrayList<>();
    Consumer<DomainEvent> observers = event -> {
        receiver.once(event, "order-activity-log", () -> log.add("confirmed"));
        receiver.once(event, "shipment-notification", () -> {
            if (observersFail) {
                throw new IllegalStateException("notification service is unavailable");
            }
            notifications.add("notified");
        });
    };

    observersFail = true;
    new OutboxDelivery(outbox, observers, Clock.fixed(T0, ZoneOffset.UTC)).deliverNext();
    observersFail = false;
    new OutboxDelivery(outbox, observers, Clock.fixed(T0.plusSeconds(2), ZoneOffset.UTC)).deliverNext();

    assertThat(log).containsExactly("confirmed");
    assertThat(notifications).containsExactly("notified");
    assertThat(outbox.pending(10)).isEmpty();
}
```

Bu teste göre birden iki alıcısı olan bir mesaj ilk denemede yarıda kalır, ikinci denemede tamamlanır. Testin sonunda log alıcısı bir kez, bildirim alıcısı da bir kez çalışmış olmalıdır.

### Payara Üzerinden Tekrar Testi

Uygulamayı derleyip Payara'yı başlatalım. Log'da `sales schema at version 5` satırını göreceğiz. Göndericiyi denediğimiz senaryoyu tekrarlayalım. Sipariş oluşturup onaylayalım, bildirim servisini kapatıp siparişi kargolayalım, yaklaşık 20 saniye bekleyip servisi açalım.

```powershell
# src\week16-transactional-outbox klasöründe
$base = "http://localhost:8080/sales/api/orders"
$body = '{"customerId":"VINET","lines":[{"productId":11,"unitPrice":14.00,"quantity":1}]}'
$id = ($body | curl.exe -s -X POST $base -H "Content-Type: application/json" --data-binary "@-" | ConvertFrom-Json).orderId
curl.exe -s -X POST "$base/$id/confirm"
New-Item payara\notifier-down -ItemType File
curl.exe -s -X POST "$base/$id/ship"
Start-Sleep -Seconds 20
Remove-Item payara\notifier-down
```

![Idempotency test](./images/week_16_13.png)

`... shipped` satırının artık bir kez yazılıyor olması gerekli. Sonraki denemelerde log alıcısı mesajı tanıyıp atlamalı, bildirim alıcısı ise servis geri gelene kadar denemeye devam etmeli. Hemen kayıt tablosuna da bakalım.

```powershell
docker exec -it java-study-notes-postgres psql -U johndoe -d postgres -c "SELECT o.seq_no, o.event_type, o.attempts, o.published_at IS NOT NULL AS published, p.receiver FROM outbox o LEFT JOIN processed_messages p ON p.message_id = o.message_id WHERE o.aggregate_id = '$id' ORDER BY o.seq_no, p.receiver"
```

![attemtps table](./images/week_16_14.png)

### Açıkta Kalan Bir Nokta Kaldı mı?

Kurduğumuz bu yapı tekrarları büyük ölçüde engellemekte ama tamamen değil. Bildirim servisi mesajı başarıyla gönderdikten sonra, kaydın commit edilmesinden önce sunucu çökerse kayıt hiç oluşmaz. Mesaj bir sonraki denemede tekrar gönderilir. Veritabanımız ile e-posta sunucusu arasında ortak bir transaction yok ve bu durumu kendi tarafımızda tamamen engelleyemeyiz.

Bu durumu ele almanın yolu dış servisin de idempotent olmasını garanti etmektir. Pek çok ödeme ve mesajlaşma servisi isteklerin başlık kısmında bir **idempotency key** kullanır ve aynı anahtarla gelen ikinci isteği yok sayar. Olay kimliği bu anahtar için en doğal aday. **CustomerNotifier** gerçek bir servise bağlandığında `eventId` değerini bu servise iletmek gerekecek.

## Mimari Kurallar ve ADR-0012

Bu bölümde aldığımız kararları [ADR-0012-Transactional Outbox: Domain Olaylarının Güvenilir Teslimatı](docs/adr/ADR-0012.md) isimli belgede toplayabiliriz. Kararlardan biri `ADR-0010` belgesini güncelliyor. Domain olayları artık kullanım senaryosunun transaction'ında CDI katmanına yayınlanmıyor ve gözlemciler `AFTER_SUCCESS` aşamasında çalışmıyor. `JSON-B` de artık sadece `rest` paketinde değil. Önceki bölümlerde yaptığımız gibi `ADR-0010`'a bir not düşüp, yeni kararı `ADR-0012`'de yazarak hareket edebiliriz.

Önceki bölümlerden farklı olarak mimari kuralları bölüm boyunca, ihtiyaç duydukça ekledik. **ArchitectureTest** sınıfında bu bölümle birlikte değişen kuralları aşağıdaki tablo ile özetleyelim.

| **Kural *(ArchRule alanı)*** | **Değişiklik** | **Neyi doğrular?** |
| --- | :---: | --- |
| **web_libraries_stay_in_rest** | Güncellendi | `jakarta.json..` listeden çıkarıldı. `JAX-RS`, Bean Validation ve MicroProfile OpenAPI hala yalnızca `rest` paketinde. |
| **json_binding_stays_at_the_edges** | Yeni | `JSON-B`'yi yalnızca `rest` ve `persistence` paketlerinin kullandığını doğrular. Domain ve application paketleri JSON'u tanımaz. |
| **application_sees_only_repository_contracts** | Güncellendi | `application` paketi `persistence` paketinden arayüzlerin yanında record'ları da *(`OutboxMessage`)* görebiliyor. |
| **domain_event_observers_wait_for_commit** | Kaldırıldı | Gözlemciler artık commit işlemini beklemiyor. |
| **domain_event_observers_run_inside_delivery** | Yeni | Domain olayı gözlemcilerinin `IN_PROGRESS` aşamasında, yani teslimat transaction'ının içinde çalıştığını doğrular. Aksi halde gözlemcinin hatası yakalanamaz ve mesaj teslim edilmiş sayılır. |
| **only_outbox_delivery_fires_domain_events** | Yeni | **Event** nesnesini yalnızca **OutboxDelivery** sınıfının kullandığını doğrular. Olayları doğrudan CDI'a yayınlayan bir sınıf outbox'ı tamamen devre dışı bırakırdı. |
| **domain_event_observers_are_idempotent** | Yeni | Domain olaylarını gözlemleyen her sınıfın **IdempotentReceiver** kullandığını doğrular. |

Mimari testleri bir kez daha çalıştırıp sonuçlardan emin olalım.

```powershell
# src\week16-transactional-outbox klasöründe
mvn -pl quality/architecture-tests -am test "-Dtest=ArchitectureTest" "-Dsurefire.failIfNoSpecifiedTests=false"
```

Önceki bölümden bu bölüme kadar olan değişiklikleri de şöyle özetleyebiliriz.

| **Paket / Modül** | **Bölüm 15** | **Bölüm 16** |
| --- | --- | --- |
| `shared-kernel` | `DomainEvent` bir işaret arayüzü | `DomainEvent` olay kimliğini de *(`eventId`)* veriyor |
| `sales.domain` | Olay record'ları | Olay record'ları kimlik de taşıyor. **Order** sınıfı değişmiyor |
| `sales.api` | DTO'lar ve `OrderingFacade` | Değişmedi |
| `sales.application` | `CdiDomainEventPublisher`, `AFTER_SUCCESS` gözlemcileri | `OutboxDomainEventPublisher`, `OutboxDispatcher`, `OutboxDelivery`, `IdempotentReceiver`. Gözlemciler teslimat transaction'ında çalışıyor |
| `sales.persistence` | Sipariş ve müşteri repository'leri | `OutboxRepository`, `ProcessedMessageRepository` ve JPA ile in-memory implementasyonları, `OrderEventJson` |
| `sales.rest` | `JAX-RS` kaynağı | Değişmedi |
| `app` | `SalesStartup` migration'ları çalıştırıyor | `SalesStartup` göndericiyi de başlatıyor. `LoggingCustomerNotifier` kapatılıp açılabiliyor |
| Şema | V1, V2, V3 | `V4__create_outbox.sql`, `V5__create_processed_messages.sql` |

Bölümün başındaki tabloya geri dönelim. Commit'ten sonra bildirim gönderdiğimizde bildirim servisi çalışmıyorsa ya da sunucu çökerse bildirim kayboluyordu. Artık olay siparişle birlikte veritabanına yazılıyor, servis geri gelene kadar bekliyor ve kaybolmuyor. Bunun bedeli, aynı olayın birden fazla kez teslim edilebilmesi. Bu bedeli de alıcıları **idempotent** yaparak karşılıyoruz. Bu bölüm boyunca **OrderService** sınıfında herhangi bir değişiklik olmadı.

---

## Bölüm Soruları

1. Olay yayıncısı şu an olayları aynı uygulamanın içindeki gözlemcilere teslim ediyor. Olayları bir mesaj kuyruğuna *(RabbitMQ gibi)* yayınlamak isteseydik **OutboxDelivery** sınıfında ne değişirdi? Kuyruğa yazma başarılı olup outbox'ın işaretlenmesi başarısız olursa ne olurdu?
2. `outbox` ve `processed_messages` tabloları sürekli büyüyor. Teslim edilmiş mesajlar ne zaman ve nasıl silinmeliler? `processed_messages` kayıtları silinirse, çok gecikmiş bir olay için tekrardan teslimat talebi geldiğinde ne olur? Kayıtların saklama süresi nasıl belirlenmelidir? *(İlgili stratejileri araştıralım)*
3. Mesajlar süresiz deneniyor. Bir mesajın teslimatı kalıcı olarak başarısız olursa *(örneğin okunamayan bir payload)* aynı siparişin sonraki tüm mesajları da sırasını bekliyor *(head-of-line blocking durumu)*. Belirli bir deneme sayısından sonra mesajı bir **dead letter** durumuna almak için şemada ve **OutboxDelivery** sınıfında neler değişmeli? Böyle bir mesaj nasıl fark edilir ve nasıl yeniden denenir?
4. Outbox'ı belirli aralıklarla sorgulayan *(polling)* bir yayıncı nesne yazdık. **Change Data Capture** yaklaşımında *(Debezium, PostgreSQL mantıksal replikasyonu)* outbox tablosundaki değişiklikler veritabanının işlem günlüğünden *(transaction log)* okunur. İki yaklaşımı gecikme, veritabanı yükü ve işletme maliyeti açısından karşılaştıralım.
5. Uygulamanın ikinci bir örneğini farklı bir portla *(`--port 8081`)* başlatalım. İki örnek de açılışta migration'ları çalıştırmayı ve göndericiyi başlatmayı deneyecek. **Flyway** bu durumda nasıl bir davranış sergiler? *(Race condition simülasyonunu çalıştırıp iki örneğin log'larında mesajların nasıl paylaşıldığını inceleyelebiliriz)*
6. **CustomerNotifier** gerçek bir SMS servisine bağlandığında olay kimliğini *(event Id)* bu servise bir **idempotency key** olarak iletmemiz gerekiyor. **CustomerNotifier** arayüzünün imzası nasıl değişmeli? Olay kimliği yerine bildirim için ayrı bir kimlik üretmek hangi durumlarda daha doğru olur?
7. **OrderShipped** olayına yeni bir alan *(örneğin kargo takip numarası)* eklendiğini düşünelim. Outbox'ta eski formatta bekleyen mesajlar ne olacak? `event_type` kolonuna bir sürüm eklemek *(`OrderShipped.v2`)* ile okuma sırasında eski formatı yenisine çeviren bir **upcaster** yazmak arasındaki farkları tartışalım.
8. Göndericinin çalışma aralığı anotasyonla birlikte sabitlendi *(`*/5 * * * * *`)*. Bu aralığı MicroProfile Config ile yapılandırılabilir hale getirmek için ne yapabiliriz?
9. Tekrar deneme mantığını kendimiz yazdık. MicroProfile Fault Tolerance'ın `@Retry` ve `@CircuitBreaker` anotasyonları bu ihtiyacı karşılar mıydı? Bellekte yapılan bir retry işlemi ile outbox'ta kalıcı olarak saklanan bir retry işlemi arasındaki fark nedir?

## Bu bölümün kodu

- [week16-transactional-outbox](src/week16-transactional-outbox)

```powershell
cd src\week16-transactional-outbox

# Bu bölümdeki tüm modüllerin testleri (Docker yoksa PostgreSQL testleri atlanır)
mvn clean install

# Yalnızca outbox ve idempotent alıcı testleri
mvn -pl sales -am test "-Dtest=*OutboxRepositoryTest,*ProcessedMessageRepositoryTest,OutboxDeliveryTest,IdempotentReceiverTest,OrderEventJsonTest" "-Dsurefire.failIfNoSpecifiedTests=false"

# Yalnızca mimari testler
mvn -pl quality/architecture-tests -am test "-Dtest=ArchitectureTest" "-Dsurefire.failIfNoSpecifiedTests=false"
```

Uygulamayı **Payara Micro** üzerinde çalıştırmak için kök klasördeki **PostgreSQL** konteynerini başlatıp **WAR** dosyasını yüklemek yeterli. **Flyway** açılışta **V4** ve **V5** migration'larını uygular ve ardından yayıncı için zamanlayıcı ayarlanır.

```powershell
docker compose up -d
cd src\week16-transactional-outbox
mvn clean install
java -jar C:\payara-micro\payara-micro-7.2026.8.jar --nocluster --systemProperties payara\local.properties --deploy app\target\sales.war
```

Bildirim servisini kapatıp açmak için uygulama çalışırken ikinci bir terminalde, `src\week16-transactional-outbox` klasöründe aşağıdaki komutları kullanabiliriz.

```powershell
New-Item payara\notifier-down -ItemType File
Remove-Item payara\notifier-down
```

Outbox'ın ve işlenen mesajların durumunu görmek içinse aşağıdaki docker komutlarını kullanabiliriz.

```powershell
docker exec -it java-study-notes-postgres psql -U johndoe -d postgres -c "SELECT seq_no, aggregate_id, event_type, attempts, next_attempt_at, published_at, last_error FROM outbox ORDER BY seq_no DESC LIMIT 10"
docker exec -it java-study-notes-postgres psql -U johndoe -d postgres -c "SELECT message_id, receiver, processed_at FROM processed_messages ORDER BY processed_at DESC LIMIT 10"
```

<!-- nav:bottom:start -->
---

| ← Önceki Bölüm | İçindekiler | Sonraki Bölüm → |
| :--- | :---: | ---: |
| [Bölüm 15: JPA ile Persistence: Entity'ler, Eşleme ve İyimser Kilitleme](java-chapter-15.md#top) | [Ders Notları](README.md#top) | |
<!-- nav:bottom:end -->
