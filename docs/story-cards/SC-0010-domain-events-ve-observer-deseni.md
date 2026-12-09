---
id: SC-0010
title: Domain Events ve Observer Deseni
category: Event-Driven & Tactical Design
tags:
  - domain-event
  - observer-pattern
  - event-driven
  - sealed-interface
  - aggregate-root
  - loose-coupling
related_chapters:
  - java-chapter-11.md
---

# Domain Events ve Observer Deseni

- **Category:** Event-Driven & Tactical Design
- **Tags:** `domain-event` `observer-pattern` `event-driven` `sealed-interface` `aggregate-root` `loose-coupling`

---

## Hikaye

[Uygulama servisleri ve manuel DI yapısını incelediğimiz hikayede](SC-0009-uygulama-servisleri-ve-manuel-di.md) `OrderService` sınıfını ince bir koordinasyon katmanı olarak bırakmıştık. İlerleyen süreçte iş biriminden yeni talepler geldiğini düşünelim. Örneğin, *"Sipariş kargoya verildiğinde müşteriye e-posta atılsın, stok düşülsün, aktivite günlüğüne kayıt yazılsın; sipariş iptal edilirse muhasebeye haber verilsin."* vb

Bunları doğrudan `OrderService.ship(...)` veya `OrderService.cancel(...)` metotlarına `emailService.send(...)`, `inventoryService.reserve(...)` şeklinde eklersek, `OrderService` kısa sürede sistemdeki her alt modülü bilen dev bir orkestratöre *(God Service)* dönüşebilir. Yeni bir bildirim kanalı eklendiğinde bile `OrderService` sınıfını açıp değiştirmeniz gerekir.

Çözüm olarak, GoF *(Gang of Four, 1994)*'un **Observer** desenini DDD dünyasındaki **Domain Event** kavramıyla birleştirebiliriz.

- **Domain Event** geçmişte gerçekleşmiş, iş jargonunda *(Ubiquitous Language)* anlamlı ve **değişmez *(immutable)*** bir olgudur. Komut reddedilebilir (`ShipOrder`), ancak olay reddedilemez netekim zaten olmuştur (`OrderShipped`).
- `Order` *(Aggregate Root)* dışarıdaki `NotificationService` veya `OrderActivityLog`'u hiç tanımaz. `confirm()`, `ship()`, `cancel()` çağrıldığında olayları yalnızca kendi içinde (`pendingEvents`) biriktirir.
- `OrderService` ise siparişi `orders.save(order)` ile kalıcı hale getirdikten sonra `events.publishAll(order.pullEvents())` çağrısını yaparak olayları `DomainEventPublisher` bileşeni üzerinden yayınlar. Böylece ilgilenen her abone *(observer)* kendi işini bağımsızca yapabilir.

### Repoda Nerede?

* `week11-domain-events` içinde:
  * `shared-kernel`: Hiçbir iş modülüne ait olmayan `DomainEvent` işaretleyici *(marker)* arayüzü bulunur *(kasten `occurredAt` veya `eventId` içermez; zaman/zarf bilgisi altyapının işidir)*.
  * `sales.domain`: `OrderEvent` `sealed interface` olarak tanımlanmıştır (`permits OrderConfirmed, OrderShipped, OrderCancelled`). Her biri değişmez bir `record`'dur ve gözlemcinin ihtiyaç duyacağı kadar bilgi *(ör. `OrderCancelled` içinde `previousStatus`)* taşır.
  * `Order`: Olayları doğrudan yayınlamaz; `pendingEvents` listesinde biriktirir ve `pullEvents()` çağrıldığında listeyi temizleyerek dışarı verir.
  * `sales.application`: `DomainEventPublisher` arayüzü ve senkron çalışan `InProcessEventPublisher` (`subscribe(Class<E>, Consumer<? super E>)`) ile `OrderActivityLog` gibi gözlemciler olaylara abone olur.

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **Gevşek Bağlılık *(Loose Coupling)*:** `Order` ve `OrderService`, siparişteki bir durum değişikliğinden kimlerin haberdar edildiğini bilmez. Yan etkisi olan yeni bir işlem *(ör. fatura kesme)* mevcut kodu değiştirmeden yeni bir abone olarak eklenir *(Open-Closed Principle)*.
- **Açık İş Jargonu *(Ubiquitous Language)*:** `OrderStatusChanged(from, to)` gibi teknik ifadeler yerine `OrderShipped`, `OrderConfirmed` gibi alan hakkında uzman kişilerin konuştuğu terimler koda yerleşir.
- **Kayıt Sonrası Yayın Güvencesi:** Olayların `orders.save(order)` sonrasında çekilip (`pullEvents()`) yayınlanması, başarısız bir kayıt işleminde hayalet olay *(phantom event)* yayınlanmasını önler.

### Eksileri *(Cons)*
- **Takip Edilebilirlik *(Traceability)* Zorluğu:** `orderService.ship(id)` çağrıldığında arka planda kaç tane abonenin tetiklendiğini tek bir metoda bakarak görmek zorlaşır.
- **Senkron Yayınlama Maliyeti:** `InProcessEventPublisher` olayları aynı thread üzerinde sırayla çalıştırır ve yavaş bir abone *(ör. dış HTTP çağrısı)* tüm gönderim isteğini yavaşlatabilir ve hata fırlatırsa ana akışı bozabilir.
- **Çift Yazma *(Dual-Write)* Riski:** Gerçek bir veritabanı ve harici mesaj kuyruğu kullanıldığında, veritabanı commit'i ile olay yayınlama arasındaki tutarlılık için **Transactional Outbox** *(bkz. Bölüm 16)* gibi ek mekanizmalar gerekebilir.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **Aggregate İçinden Doğrudan Event Yayınlamak:** `Order.confirm()` içinde statik bir `EventBus.publish(...)` çağırmak. `orders.save(order)` başarısız olup rollback edildiğinde bile olay çoktan yayınlanmış olur.
- **Teknik ve Genel Olay İsimleri:** `OrderUpdated` veya `StatusChanged` gibi içi boş olaylar yerine, iş anlamı taşıyan `OrderShipped` ve `OrderCancelled` tercih edilmelidir.
- **Olay İçine Tüm Aggregate'i Koymak:** `OrderShipped(Order order)` gibi değiştirilebilir bir domain nesnesini olaya koymak hem kapsüllemeyi deler hem de serileştirmeyi zorlaştırır. Sadece gerekli değerleri *(ID ve ilgili alanlar)* taşıyan `record` kullanmak gerekir.

---

## Öğrenciler İçin Düşündürücü Soru

> `OrderService.change(...)` içinde `orders.save(order)` çağrısı hemen ardından `events.publishAll(order.pullEvents())` geliyor. Peki gerçek bir veritabanı transaction'ında `publishAll` içindeki bir abone *(örneğin e-posta servisi)* exception fırlatırsa ne olur? Veritabanı rollback mi edilmelidir, yoksa olay zaten gerçekleşmiş sayılıp başka bir mekanizmayla mı *(asenkron / outbox)* telafi edilmelidir?

---

## Kaynaklar

1. **Makale:** Martin Fowler — *Domain Event*  
   https://martinfowler.com/eaaDev/DomainEvent.html
2. **Kitap:** Vaughn Vernon — *Implementing Domain-Driven Design* (Addison-Wesley, 2013) — *Domain Events* bölümü.
3. **Kitap:** Erich Gamma, Richard Helm, Ralph Johnson, John Vlissides — *Design Patterns: Elements of Reusable Object-Oriented Software* (Addison-Wesley, 1994) — *Observer* bölümü.
4. **Repo İçi İlgili Notlar:**
   - [Bölüm 11: Domain Events ve Observer Deseni](../../java-chapter-11.md)
