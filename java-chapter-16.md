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

![Week 16 - 00](images/week_16_00.png)

Bu çıktıyı değerlendirmeye çalışalım.

- **Transaction** commit edildi. `AFTER_SUCCESS` gözlemcileri commit'ten sonra çalıştı. Aynı olayın iki gözlemcisinden **OrderActivityLog** başarılı oldu, **ShipmentNotificationHandler** ise hata aldı.
- Commit'ten sonra çalışan bir gözlemcinin hatası transaction'ı geri alamaz, çünkü geri alınacak bir transaction kalmamıştır. **CDI** bu yüzden hatayı sadece log'a yazar ve isteği yapan istemci `HTTP 200 OK` cevabını alır.
- Bildirim servisini tekrar açtık ama hiçbir şey olmadı. Müşteriye kargo bildirimi hiçbir zaman gitmeyecek. Veritabanında bildirimin gönderilmediğine dair bir iz de yok. Elimizdeki tek kanıt, birinin okuması gereken bir hata satırı.

Gözlemci hata vermeseydi bile aynı sonuca ulaşabilirdik. Commit ile gözlemcinin çalışması arasındaki kısa sürede sunucu çökerse *(bir dağıtım sırasında yeniden başlatma, bellek yetersizliği, Kubernetes'in pod'u öldürmesi gibi)* olay sadece bellekte yaşadığı için kaybolacaktı. *(Bu durumu elle zamanlayarak göstermek zor)* Değişiklik kalıcı, olay ise geçici.

Domain olayları şu anda sadece bellekte yaşıyor. Siparişin yeni durumu veritabanında kalıcı ama *bu değişiklik için kime ne haber verilmeli* bilgisi kalıcı değil. **Transactional Outbox** ile bu bilgiyi de siparişle aynı transaction'da kalıcı hale getirmeyi amaçlıyoruz.

// DEVAM EDECEK

<!-- nav:bottom:start -->
---

| ← Önceki Bölüm | İçindekiler | Sonraki Bölüm → |
| :--- | :---: | ---: |
| [Bölüm 15: JPA ile Persistence: Entity'ler, Eşleme ve İyimser Kilitleme](java-chapter-15.md#top) | [Ders Notları](README.md#top) |  |
<!-- nav:bottom:end -->
