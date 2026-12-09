---
id: SC-0015
title: Transactional Outbox ve Güvenilir Olay Dağıtımı
category: Distributed Systems & Reliability
tags:
  - transactional-outbox
  - dual-write
  - domain-event
  - at-least-once
  - idempotency
  - jakarta-concurrency
  - skip-locked
related_chapters:
  - java-chapter-16.md
---

# Transactional Outbox ve Güvenilir Olay Dağıtımı

- **Category:** Distributed Systems & Reliability
- **Tags:** `transactional-outbox` `dual-write` `domain-event` `at-least-once` `idempotency` `jakarta-concurrency` `skip-locked`

---

## Hikaye

[CDI, JTA ve JAX-RS ile uygulama sunucusuna geçtiğimiz hikayede](SC-0013-cdi-jta-ve-jax-rs-ile-uygulama-sunucusuna-gecis.md) olayları `AFTER_SUCCESS` fazıyla commit sonrasına ertelemiştik. Böylece geri alınan *(rollback)* bir sipariş için müşteriye bildirim gitmiyordu. Peki şöyle bir senaryoyu göz önüne alırsak ne olur? Sipariş, veritabanına başarıyla commit edildi ve tam 2 milisaniye sonra e-posta/bildirim servisi çöktü ya da sunucu kapandı. Bu durumda sipariş veritabanında `SHIPPED` görünür ama müşteri bildirimi sonsuza dek kaybolur.

Tersini yapıp önce bildirim gönderirsek, bu kez de veritabanı commit'i başarısız olduğunda müşteri hiç kargolanmamış bir sipariş için bildirim alır. İki ayrı kaynağı *(veritabanı + dış bildirim/kuyruk)* tek bir atomik işlem altında ele alamama sorununa **Dual Write Problem** *(Çift Yazma Problemi)* de denir.

Çözümlerden birisi **Transactional Outbox** desenini kullanmaktır.

1. `OrderService` olayları doğrudan dışarı göndermek yerine, siparişi kaydettiği aynı JTA transaction içindeki bir `outbox` tablosuna JSON formatında yazar. Böylece ya `sipariş + olay` birlikte kaydedilir ya da ikisi de geri alınır.
2. Arka planda çalışan bir zamanlanmış görev *(Dispatcher)* periyodik olarak `outbox` tablosunu kontrol eder, sıradaki bekleyen mesajı kilitler (`FOR UPDATE SKIP LOCKED`), alıcıya teslim eder ve başarılı olursa `published` olarak işaretler. Eğer hata alırsa sonraki turda tekrar dener.

Bu mimari **"En Az Bir Kez Teslimat"** *(At-Least-Once Delivery)* garantisi de verir. Ancak ağ kesilir ve mesaj gönderildikten hemen sonra `markPublished` başarısız olursa aynı olay ikinci kez teslim edilebilir. İşte bu yüzden alıcıların da **Idempotent** *(aynı olayı birden fazla kez alsa bile sonucu bozmayan aktör)* olması gerekir.

### Repoda Nerede?

* `week16-transactional-outbox` içinde:
  * `OutboxDomainEventPublisher`: `OrderService` içinde çağrıldığında olayları hemen yayınlamak yerine `OutboxRepository.append(...)` ile aynı veritabanı transaction'ına yazar.
  * `OutboxEntity` & `JpaOutboxRepository`: Olayları `JSON-B` ile serileştirip PostgreSQL `outbox` tablosuna (`jsonb` kolonu) kaydeder. `claimNext(Instant now)` metodu birden fazla uygulama örneğinin aynı mesajı almasını önlemek için `FOR UPDATE SKIP LOCKED` kullanır.
  * `OutboxDispatcher` & `OutboxDelivery`: **Jakarta Concurrency 3.1** (`@Asynchronous(runAt = @Schedule(cron = "*/5 * * * * *"))`) ile her 5 saniyede bir bekleyen olayları işler; hata durumunda `markFailed` ile yeniden deneme zamanı (`nextAttemptAt`) belirler.
  * `LoggingCustomerNotifier`: `sales.notifier.outage-file` ayarı üzerinden yapay kesinti simülasyonu yaparak sistemin çökme/geri gelme davranışını gözlemlemeyi sağlar.

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **Kayıpsız Olay Garantisi *(No Lost Events)*:** Veritabanı commit'i ile olay kaydı aynı ACID transaction'ında birleştiği için commit sonrası sunucu çökse bile olay `outbox` tablosunda güvenle bekler.
- **Yatay Ölçeklenebilir Dağıtım:** `FOR UPDATE SKIP LOCKED` sayesinde birden fazla uygulama sunucusu aynı anda `outbox` tablosunu okuyup birbirini beklemeden farklı mesajları işleyebilir.
- **Kesintilere Dayanıklılık *(Resilience)*:** Bildirim servisi geçici olarak çöktüğünde ana sipariş işlemi (`POST /orders/{id}/ship`) bundan etkilenip hata vermez. Servis düzeldiğinde dispatcher bekleyen mesajları teslim eder.

### Eksileri *(Cons)*
- **Nihai Tutarlılık *(Eventual Consistency)*:** Siparişin kargolanması ile bildirimin gitmesi arasında birkaç saniyelik *(polling aralığı kadar)* gecikme oluşur.
- **Idempotency Zorunluluğu:** *At-least-once* garantisi aynı olayın nadiren iki kez teslim edilebilmesi anlamına gelir; alıcı tarafın (`messageId` veya iş anahtarı ile) tekilleştirme *(deduplication)* yapması gerekir.
- **Ek Tablo ve Operasyonel Yük:** `outbox` tablosunun büyümesini önlemek için yayınlanmış eski kayıtların temizlenmesi *(archiving/cleanup)* ve sürekli başarısız olan *(dead-letter)* mesajların izlenmesi gerekir.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **DB Transaction Açıkken Dış HTTP/SMTP Çağrısı Yapmak:** "Garanti olsun" diyerek veritabanı transaction'ını kapatmadan önce e-posta veya REST isteği atmak. Dış servis 30 saniye yanıt vermezse veritabanı bağlantısı ve satır kilitleri 30 saniye boyunca kilitli kalır.
- **`SKIP LOCKED` Olmadan Çoklu Sunucu Çalıştırmak:** Birden fazla pod/sunucu `SELECT * FROM outbox WHERE published_at IS NULL` çalıştırırsa hepsi aynı mesajı alıp müşteriye aynı e-postayı defalarca göndermeye çalışabilir.
- **Alıcıyı Idempotent Tasarlamamak:** *"Mesaj zaten bir kere gelir"* varsayımıyla örneğin her `OrderConfirmed` olayında stoktan tekrar düşmek veya müşteriye tekrar fatura kesmek gibi hatalara yol açabilir.

---

## Öğrenciler İçin Düşündürücü Soru

> `OutboxDispatcher` 5 saniyede bir veritabanına sorgu atarak *(polling)* bekleyen olayları topluyor. Sistemdeki olay trafiği dakikada birkaç yüz binden milyonlara çıktığında bu polling yaklaşımı veritabanı üzerinde nasıl bir baskı oluşturur? Bu baskıyı azaltmak için veritabanı loglarını okuyan **Change Data Capture *(CDC - ör. Debezium)*** yaklaşımı ile polling tabanlı outbox arasında ne gibi farklar vardır?

---

## Kaynaklar

1. **Desen Kataloğu:** Chris Richardson — *Pattern: Transactional outbox*  
   https://microservices.io/patterns/data/transactional-outbox.html
2. **Kitap:** Martin Kleppmann — *Designing Data-Intensive Applications* (O'Reilly, 2017) — *Distributed Transactions, Dual Writes & Idempotency* bölümleri.
3. **Repo İçi İlgili Notlar:**
   - [Bölüm 16: Transactional Outbox: Domain Olaylarını Güvenilir Şekilde Dağıtmak](../../java-chapter-16.md)
