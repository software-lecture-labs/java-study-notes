---
id: SC-0001
title: Domain Katmanındaki İş Kuralları
category: Architectural Behavior
tags:
  - ddd
  - domain-layer
  - rich-domain-model
  - anemic-domain-model
  - business-rules
  - invariants
  - encapsulation
related_chapters:
  - java-chapter-03.md
  - java-chapter-04.md
---

# Domain Katmanındaki İş Kuralları

- **Category:** Architectural Behavior
- **Tags:** `ddd` `domain-layer` `rich-domain-model` `anemic-domain-model` `business-rules` `invariants` `encapsulation`

---

## Hikaye

Bir e-ticaret ekibinin ilk sprint'inde sipariş bilgilerini tutacak `Order` isimli bir sınıf tasarladığını düşünelim. İlk refleks genellikle veritabanı tablosunu birebir yansıtan, sadece `getter` ve `setter` metotlarından oluşan bir sınıf yazmaktır *(bkz. `AnemicOrder`)*. Başta her şey hızlı ilerler; ancak zamanla çeşitli iş kuralları *(business rules)* gündeme gelmeye başlar. Örneğin;

- Bir siparişe en fazla 50 kalem *(order line)* eklenebilir.
- Kalem veya teslimat adresi *(shipping address)* olmayan bir sipariş onaylanamaz *(confirm)*.
- Kargoya verilmiş *(shipped)* bir siparişin adresi değiştirilemez ya da iptal edilemez.

Eğer `Order` sınıfı yalnızca veri tutan bir **anemik alan modeli** *(Anemic Domain Model)* ise, bu kurallar `OrderService`, `CheckoutController` veya bir yardımcı hesaplama sınıfı *(helper/calculator)* içine dağılır. Bir gün başka bir geliştirici yeni bir uç nokta *(endpoint)* veya toplu işlem *(batch job)* eklediğinde aynı kontrolleri yazmayı unutabilir. Sonuç olarak veritabanında tutarsız, adresi olmayan ama "onaylanmış" sipariş kayıtları oluşabilir.

**Alan Güdümlü Tasarım** *(Domain-Driven Design - DDD)* yaklaşımında ise bu sorumluluk doğrudan **alan katmanı** *(Domain Layer)* içindeki nesnelere verilir. Amaç, alan modelini *(domain model)* sistemin başka bir yerine veya başka bir mimariye taşırken bile sahip olması gereken **değişmez kuralları** *(invariants)* yanında taşımasıdır. Böylece `Order` **zenginleştirilmiş bir nesne** *(Rich Entity)* haline gelir ve kendi tutarlılığını *(consistency)* **kapsülleme** *(Encapsulation)* ile korur.

### Repoda Nerede?

* `week03` içindeki `AnemicOrder` sadece `setStatus(...)`, `getLines()` gibi metotlar sunar; dışarıdaki herkes listeye doğrudan müdahale edebilir.
* `week04` içindeki `Order` ise `addLine(...)`, `confirm()`, `shipTo(...)`, `ship(...)` gibi **davranışsal metotlar** *(behavioral methods)* sunar:
  * `MAX_LINES = 50` sınırını kendisi denetler.
  * Onay öncesi eksik parça varsa `IncompleteOrderException` fırlatır.
  * Geçersiz durum geçişlerini *(invalid state transitions)* `OrderStatus` **durum makinesi** *(State Machine)* üzerinden engeller.

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **Tek Doğruluk Kaynağı *(Single Source of Truth)*:** Bir iş kuralı tek bir yerde yaşar; farklı servis veya ekranlarda tekrar edilmez.
- **Her Zaman Geçerli Durum *(Always-Valid State)*:** Nesne dışarıdan tutarsız bir duruma sokulamaz *(invariant protection)*.
- **Yüksek Uyum *(High Cohesion)* ve Test Edilebilirlik *(Testability)*:** İş kuralları veritabanı, HTTP veya uygulama sunucusu olmadan saf birim testlerle *(unit tests)* hızlıca test edilebilir.
- **Taşınabilirlik *(Portability)*:** Alan modeli, altyapı *(infrastructure)* veya sunum *(presentation)* katmanından bağımsız olarak yaşar.

### Eksileri *(Cons)*
- **Öğrenme Eğrisi *(Learning Curve)*:** Klasik CRUD *(Create, Read, Update, Delete)* alışkanlığına sahip geliştiriciler için başlangıçta alışması zor olabilir.
- **ORM Eşleme Sürtünmesi *(Object-Relational Mapping Friction)*:** JPA gibi araçlar varsayılan yapıcı *(default constructor)* veya alan erişimi ister; bazen depolama modeli *(persistence model)* ile alan modelini *(domain model)* ayırmak gerekebilir *(bkz. Bölüm 15)*.
- **Servis Katmanı ile Sınır Bulanıklığı *(Boundary Ambiguity)*:** Birden fazla *aggregate root* veya dış sistem gerektiren kuralların `Entity` içinde mi yoksa bir **alan servisi** *(Domain Service)* içinde mi duracağına dikkatle karar verilmelidir.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **Anemik Alan Modeli *(Anemic Domain Model)*:** Tüm alan kurallarını `OrderService` veya `OrderValidator` gibi dış sınıflara yığıp `Order` nesnesini sadece `getter`/`setter` taşıyan bir veri çantasına dönüştürmek. Bu durumda iş kuralları tekrar eder ve yeni bir geliştirici doğrudan `order.setStatus(...)` çağırarak tutarsız veri üretebilir.
- **Her Şeyi Entity İçine Yığmak *(God Entity)*:** Dış API çağrıları, e-posta gönderimi veya veritabanı sorguları gibi altyapı *(infrastructure)* işlerini domain nesnesinin içine koymak da başka bir uçtur ve bağımsızlığı bozar.

---

## Öğrenciler İçin Düşündürücü Soru

> `Order` sınıfının `addLine` metodunda `MAX_LINES = 50` kuralını kontrol ediyoruz. Peki "Bir müşterinin aynı gün içinde toplam 10.000 TL üzeri siparişi olamaz" kuralını `Order` sınıfının içinde mi, yoksa bir **alan servisi** *(Domain Service)* veya **uygulama servisi** *(Application Service)* içinde mi kontrol edersiniz? Neden?

---

## Kaynaklar

1. **Makale:** Martin Fowler — *Anemic Domain Model*  
   https://martinfowler.com/bliki/AnemicDomainModel.html
2. **Kitap:** Eric Evans — *Domain-Driven Design: Tackling Complexity in the Heart of Software* (Addison-Wesley, 2003) — *Model-Driven Design & Entities / Domain Layer* bölümleri.
3. **Kitap:** Vaughn Vernon — *Implementing Domain-Driven Design* (Addison-Wesley, 2013) — *Entities & Aggregates* bölümleri.
4. **Repo İçi İlgili Notlar:**
   - [Bölüm 03: Money Value Object ve Rich Entity Tasarımı](../../java-chapter-03.md)
   - [Bölüm 04: Aggregate Sınırları, State Machine ve Domain Exception'lar](../../java-chapter-04.md)
