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
cd C:\Users\burak\Development\study-notes\src\week16-transactional-outbox
mvn clean install
java -jar C:\payara-micro\payara-micro-7.2026.8.jar --nocluster --systemProperties payara\local.properties --deploy app\target\sales.war
```

İkinci bir terminalde bir sipariş oluşturup onaylayalım. Ardından bildirim servisini kapatıp siparişi kargolayalım ve servisi tekrar açalım.

```powershell
cd C:\Users\burak\Development\study-notes\src\week16-transactional-outbox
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
cd C:\Users\burak\Development\study-notes\src\week16-transactional-outbox
mvn clean install
mvn -pl sales -am test "-Dtest=OrderEventJsonTest,InMemoryOutboxRepositoryTest,JpaOutboxRepositoryTest,PostgresOutboxRepositoryTest" "-Dsurefire.failIfNoSpecifiedTests=false"
```

![Week 16-01](./images/week_16_01.png)

### Payara Üzerinde Görelim

Payara'yı başlatalım. Açılışta Flyway yeni migration'ı uygulayacak ve log'da `sales schema at version 4` satırını göreceğiz. İkinci terminalde, önceki adımdaki gibi bildirim servisi kapalıyken bir siparişi onaylayıp kargolayalım.

```powershell
cd C:\Users\burak\Development\study-notes\src\week16-transactional-outbox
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

// DEVAM EDECEK

<!-- nav:bottom:start -->
---

| ← Önceki Bölüm | İçindekiler | Sonraki Bölüm → |
| :--- | :---: | ---: |
| [Bölüm 15: JPA ile Persistence: Entity'ler, Eşleme ve İyimser Kilitleme](java-chapter-15.md#top) | [Ders Notları](README.md#top) | |
<!-- nav:bottom:end -->
