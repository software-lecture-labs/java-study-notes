---
id: SC-0006
title: Typed Identity ve Nesne Üretim Desenleri
category: Creational & Domain Modeling
tags:
  - typed-identity
  - static-factory
  - factory-pattern
  - builder-pattern
  - test-data-builder
  - value-object
related_chapters:
  - java-chapter-07.md
---

# Typed Identity ve Nesne Üretim Desenleri

- **Category:** Creational & Domain Modeling
- **Tags:** `typed-identity` `static-factory` `factory-pattern` `builder-pattern` `test-data-builder` `value-object`

---

## Hikaye

Bir metot imzasında `findOrder(int orderId, int productId, String customerId)` şeklinde bir imza gördüğünüzü düşünün. Çağıran kişi sipariş ve ürün numarası sıralarını karıştırıp yanlışlıkla `findOrder(productId, orderId, customerId)` şeklinde kod yazarsa derleyici hiçbir uyarı vermeyecektir. Çünkü her ikisi de `int` türündendir. Benzer şekilde `new Address("Lisbon", "Lisbon Main", ...)` çağrısında sokak ile şehir yer değiştirse bile kod sorunsuz olarak derlenir.

[Value Object ve Money tasarımını incelediğimiz hikayede](SC-0002-value-object-ve-money-tasarimi.md) ilkel tiplerin *(primitives)* neden riskli olduğunu görmüştük. Aynı çözümü kimliklere *(identity)* uyguladığımızda **Typed Identity** elde ederiz. Bu yaklaşımda `OrderId(int value)` ve `CustomerId(String value)` birer `record` olarak tanımlanır. Artık `OrderId` bekleyen bir yere `productId` geçiremeyiz. Üstelik `CustomerId` varsa kendi formatlama kuralını *(5 büyük harf: `^[A-Z]{5}$`)* her yerde tekrar edilmeden kendisi doğrulayabilir.

Kimlikleri güvenceye aldıktan sonra ikinci bir soru daha gelir: **Bu nesneleri nerede ve nasıl üreteceğiz?**
Tek bir yapıcı metod *(constructor)* her senaryoyu karşılamaya yetmez. Bu nedenle farklı üretim desenlerini kullanırız:

1. **Static Factory (`OrderId.of(10248)`, `CustomerId.of("VINET")`):** Yapıcının aksine anlamlı bir isim taşır ve okunabilirliği artırır.
2. **Factory (`OrderFactory`):** Üretim ortamında yeni bir sipariş açarken bir **ID üretici** *(OrderIdGenerator)* ve **zaman kaynağı** *(Clock)* gerektirebilir. `Order` sınıfını bu dış bağımlılıklarla kirletmek yerine, üretim sorumluluğunu `OrderFactory.draftFor(customer)` metoduna verebiliriz.
3. **Builder (`OrderBuilder`):** Özellikle testlerde bir siparişi `CONFIRMED` veya `SHIPPED` gibi durumlara çekmek için birkaç satır hazırlık kodu yazmak yerine, akıcı *(fluent)* bir arayüzle `OrderBuilder.anOrder().withLine(...).confirmed().build()` ilerleyebiliriz.

### Repoda Nerede?

* `week07-step3-builder` içinde:
  * `OrderId` ve `CustomerId` `record` tipleri **Typed Identity** olarak tanımlanmıştır; negatif ID veya geçersiz müşteri kodu daha nesne oluşurken reddedilir.
  * `OrderFactory`, `OrderIdGenerator` ve `Clock` bağımlılıklarını alarak varsayılan teslimat adresiyle taslak sipariş (`draftFor`) üretir.
  * `src/test/java/OrderBuilder.java` ise **Test Data Builder** desenini uygular; varsayılan müşteri, tarih ve adres bilgileriyle testlerin yalnızca test ettiği senaryoya odaklanmasını sağlar.

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **Derleme Zamanında *(Compile-Time)* Güvenlik:** `OrderId` ile `CustomerId` veya `ProductId` parametrelerinin yanlışlıkla yer değiştirmesi imkansız hale gelir.
- **Merkezi Doğrulama:** Kimlik formatı *(ör. 5 harfli müşteri kodu)* tek bir `record` içinde korunur.
- **Bağımlılıktan Arınmış Domain Nesneleri:** `Order` sınıfı `Clock` veya `OrderIdGenerator` gibi bağımlılıkları bilmez. Bu işi `OrderFactory` üstlenir.
- **Okunabilir ve Bakımı Kolay Testler:** `Test Data Builder` sayesinde `Order` yapıcısına yeni bir parametre eklendiğinde onlarca test dosyasını değil, yalnızca `OrderBuilder` sınıfını güncellemek yeterli olur.

### Eksileri *(Cons)*
- **Ekstra Tip ve Sarmalama *(Wrapper)* Kalabalığı:** Her kimlik tipi için ayrı `record` yazmak ve persistence/API sınırlarında `.value()` ile açıp tekrar sarmalamak ekstra kod gerektirir.
- **Bellek ve Serileştirme Ayarı:** JSON *(Jackson/JSON-B)* veya JPA katmanında `OrderId`'nin düz bir `int` gibi serileştirilmesi için ek yapılandırma gerekebilir.
- **Yanlış Kullanılan Builder Riski:** Üretim kodunda zorunlu alanları olan bir nesne için `Builder` kullanmak, eksik alanların derleme zamanında değil çalışma zamanında *(runtime)* yakalanmasına yol açabilir.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **Telescoping Constructor:** İsteğe bağlı parametreler arttıkça `Order(id)`, `Order(id, customer)`, `Order(id, customer, date)`, `Order(id, customer, date, address)` şeklinde çoğalan yapıcı zincirleri yazmak.
- **Domain Nesnesinin İçinde `LocalDate.now()` veya `UUID.randomUUID()` Çağırmak:** Zamanı veya ID üretimini `Order` içine gömmek testleri deterministik olmaktan çıkarır. Bunun yerine `Clock` ve `OrderIdGenerator` gibi dinamik değişen değerleri olan bağımlılıkları `OrderFactory` üzerinden, dışarıdan vermek gerekir.
- **Zorunlu Alanları Gizleyen Production Builder:** `OrderId` ve `CustomerId` olmadan var olamayacak bir nesneyi parametresiz `new OrderBuilder().build()` ile yarım yamalak üretmeye izin vermek.

---

## Öğrenciler İçin Düşündürücü Soru

> `OrderBuilder` sınıfı `week07-step3-builder` içinde `src/test/java` altında yer alırken, `OrderFactory` `src/main/java` altında yer alıyor. Sizce bir **Builder** sınıfını üretim kodunda *(production)* kullanmak hangi durumlarda mantıklı, hangi durumlarda tehlikelidir?

---

## Kaynaklar

1. **Kitap:** Joshua Bloch — *Effective Java* (3rd Edition, Addison-Wesley, 2018) — *Item 1: Consider static factory methods instead of constructors* ve *Item 2: Consider a builder when faced with many constructor parameters*.
2. **Makale:** Martin Fowler — *Object Mother* *(Test veri üretim yaklaşımları ve Builder ilişkisi)*  
   https://martinfowler.com/bliki/ObjectMother.html
3. **Repo İçi İlgili Notlar:**
   - [Bölüm 07: Typed Identity, Static Factory, Factory ve Builder ile Nesne Üretimi](../../java-chapter-07.md)
