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

// DEVAM EDECEK

<!-- nav:bottom:start -->
---

| ← Önceki Bölüm | İçindekiler | Sonraki Bölüm → |
| :--- | :---: | ---: |
| [Bölüm 15: JPA ile Persistence: Entity'ler, Eşleme ve İyimser Kilitleme](java-chapter-15.md#top) | [Ders Notları](README.md#top) |  |
<!-- nav:bottom:end -->
