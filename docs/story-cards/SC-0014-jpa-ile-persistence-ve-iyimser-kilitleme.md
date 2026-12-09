---
id: SC-0014
title: JPA ile Persistence, Ayrı Entity Eşleme ve Optimistic Locking
category: Persistence & Data Access
tags:
  - jpa
  - eclipselink
  - persistence-entity
  - optimistic-locking
  - join-fetch
  - n-plus-one
  - flyway
related_chapters:
  - java-chapter-15.md
---

# JPA ile Persistence, Ayrı Entity Eşleme ve Optimistic Locking

- **Category:** Persistence & Data Access
- **Tags:** `jpa` `eclipselink` `persistence-entity` `optimistic-locking` `join-fetch` `n-plus-one` `flyway`

---

## Hikaye

[Persistence boundary ve JDBC yapısını incelediğimiz hikayede](SC-0011-persistence-boundary-jdbc-ve-flyway.md) her alan için `INSERT`, `UPDATE` ve `ResultSet` eşlemesini elle yazmıştık. Şimdi bunu **Jakarta Persistence *(JPA / EclipseLink)*** ile otomatikleştirmek istiyoruz. Ancak karşımıza iki kritik soru var;

1. **Domain Modelini JPA'ya Teslim Etmeli miyiz?** JPA, yöneteceği sınıflardan parametresiz bir yapıcı *(default constructor)*, değiştirilebilir alanlar ve `@Entity` / `@Table` anotasyonları bekler. Oysa bizim `Order` ve `Customer` sınıflarımız `final` alanlı, setter'sız ve framework'ten tamamen bağımsızdır *(ArchUnit: `domain_is_framework_free`)*. Eğer doğrudan `Order` sınıfının üzerine `@Entity` koyarsak, veritabanı şeması değiştikçe domain modelimiz de şekil değiştirmek zorunda kalır. Çözüm olarak `persistence` paketi içinde yalnızca veritabanı eşlemesi için ayrı persistence entity nesneleri (`OrderEntity`, `CustomerEntity`) tutabiliriz. `Order` ile `OrderEntity` arasındaki dönüşümü ise repository üstlenir.
2. **Aynı Anda İki Kullanıcı Aynı Siparişi Güncellerse Ne Olur *(Lost Update)*?** İki istek aynı anda `DRAFT` durumundaki `10248` numaralı siparişi okur. Sonrasında taraflardan birisi siparişi onaylar (`confirm`), diğeri iptal eder (`cancel`). Hiçbir önlem yoksa son `UPDATE` ilkini sessizce ezebilir. Bunu önlemek için tabloya bir `version` sütunu ekleyip, JPA'da `@Version` ile **İyimser Kilitleme *(Optimistic Locking)*** uygulayabiliriz. Güncelleme sırasında `version` uyuşmazsa JPA bir `OptimisticLockException` hatası fırlatır ve repository bunu `ConcurrentOrderChangeException` olarak değerlendirip HTTP `409 Conflict` şeklinde yukarı taşır.

3. ### Repoda Nerede?

* `week15-jpa-persistence` içinde:
  * `sales.persistence.OrderEntity` & `CustomerEntity`: `@Entity`, `@Table`, `@Embedded` (`AddressColumns`), `@ElementCollection` (`OrderLineColumns`) ve `@Version` anotasyonlarıyla yalnızca veritabanı eşlemesini üstlenir; `Order` ve `Customer` domain sınıflarına tek bir JPA anotasyonu eklenmez.
  * `JpaOrderRepository`: `save(...)` içinde `entityManager.merge(OrderEntity.from(order))` ve `flush()` kullanır; `OptimisticLockException` yakalandığında `ConcurrentOrderChangeException` fırlatır.
  * `findAll()` içinde `LEFT JOIN FETCH o.lines` JPQL sorgusu kullanılarak **N+1 sorgu problemi** önlenir.
  * Şema sahipliği JPA'nın otomatik tablo üretimine (`hbm2ddl`) bırakılmaz; `V1__...` ve `V3__add_order_version.sql` dosyalarıyla yine **Flyway** tarafından yönetilir.

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **Saf Domain Koruması:** `Order` ve `Customer` gibi domain nesneleri değişmezliğini *(final alanlar, setter'sızlık)* ve framework bağımsızlığını yüzde yüz korur. `OrderEntity` sadece depolama için bir ayrıntıdır.
- **Lost Update Koruması *(`@Version`)*:** Veri tabanı satır kilidi *(pessimistic lock)* tutmadan, eşzamanlı çakışmaları güvenli biçimde yakalar ve istemciye `409 Conflict` olarak bildirir.
- **Azalan SQL İşçiliği:** `merge`, `@ElementCollection` ve `JOIN FETCH` gibi ekipmanlar sayesinde satır ekleme/güncelleme/silme gibi işlemlerde kullanılan SQL ifadeleri elle yazılmaz.
- **Şema Kontrolü:** Flyway sayesinde veritabanı şeması versiyonlanır (`schema-generation = none`), JPA yalnızca var olan tabloya bağlanır.

### Eksileri *(Cons)*
- **Çift Model ve Dönüşüm Maliyeti:** Hem `domain.Order` hem `persistence.OrderEntity` tutulur. Her yeni alan iki sınıfa ve `from` / `toDomain` dönüşümlerine eklenmek zorunda kalır.
- **Sürüm *(Version)* Taşıma İhtiyacı:** `Optimistic Locking` mekanizmasının çalışabilmesi için domain nesnesinin de okunduğu andaki `version` bilgisini taşıması gerekir *(aksi halde `merge` güncel sürümü bilemez)*.
- **Gizli SQL ve N+1 Tuzağı:** `@ElementCollection` veya ilişkiler varsayılan olarak *lazy* modda yüklenebilir. `JOIN FETCH` unutulursa 100 sipariş için 101 SQL sorgusu çalışır.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **Domain Entity = JPA Entity Yapmak:** Kolaylık olsun diye `Order` sınıfına `@Entity`, boş yapıcı ve `setter` eklemek. Bu durum hem domain sınırlarını zayıflatır hem de ORM kurallarını *(lazy proxy, equal/hash Code sorunları)* iş modelinin kalbine taşır.
- **Üretim Ortamında `jakarta.persistence.schema-generation` Açmak:** Tabloları JPA'ya otomatik ürettirmek (`create`/`drop-and-create`) yerine şema değişimlerini mutlaka Flyway ile yönetmek gerekir.
- **N+1 Sorgu Problemine Göz Yummak:** `SELECT o FROM OrderEntity o` çekip döngü içinde `o.getLines()` okumak. Koleksiyonların birlikte yükleneceği sorgularda `JOIN FETCH` kullanılmalıdır.
- **`OptimisticLockException` İstisnasını Yutmak veya `500` Dönmek:** Eşzamanlı güncelleme hatasını `409 Conflict` olarak modellememek, istemcinin siparişi yeniden okuyup tekrar denemesini *(retry)* engeller.

---

## Öğrenciler İçin Düşündürücü Soru

> `OrderEntity` içinde `@Version` kullanıyoruz ve `Order` nesnesi domain katmanında bu sürüm numarasını (`long version`) taşıyor. Sizce `version` alanı saf bir iş kavramı mıdır yoksa teknik bir persistence ayrıntısı mıdır? Domain modelini kirletmeden eşzamanlı çakışmaları *(optimistic locking)* yönetmenin başka hangi yolları vardır *(ör. ETag / If-Match veya persistence katmanında sürüm önbelleği)*?

---

## Kaynaklar

1. **Resmi Spesifikasyon:** Eclipse Foundation — *Jakarta Persistence 3.2*  
   https://jakarta.ee/specifications/persistence/3.2/
2. **Kitap:** Vaughn Vernon — *Implementing Domain-Driven Design* (Addison-Wesley, 2013) — *Repositories & Separating Domain Model from Persistence Model* bölümleri.
3. **Repo İçi İlgili Notlar:**
   - [Bölüm 15: JPA ile Persistence: Entity'ler, Eşleme ve İyimser Kilitleme](../../java-chapter-15.md)
