---
id: SC-0003
title: Aggregate Sınırları ve State Machine
category: Domain Modeling
tags:
  - ddd
  - aggregate-root
  - state-machine
  - enum
  - domain-exception
  - consistency-boundary
related_chapters:
  - java-chapter-04.md
---

# Aggregate Sınırları ve State Machine

- **Category:** Domain Modeling
- **Tags:** `ddd` `aggregate-root` `state-machine` `enum` `domain-exception` `consistency-boundary`

---

## Hikaye

Bir sipariş sistemi büyüdükçe nesneler arasındaki ilişkiler karmaşıklaşır: Bir `Order` içinde birden fazla `OrderLine` nesnesi vardır ve ayrıca bir `Customer` ile ilişkilidir. Eğer dışarıdaki kodlar `order.getLines().add(...)` gibi bir çağrıyla sipariş kalemlerine doğrudan erişebiliyor veya `order.setStatus(OrderStatus.SHIPPED)` diyerek durumu keyfi biçimde değiştirebiliyorsa, iki büyük tehlike ortaya çıkar:

1. **Bütünlük sınırının *(consistency boundary)* delinmesi:** `Order` toplam satır sayısını *(MAX_LINES = 50)* ya da toplam tutarı koruyamaz, çünkü satırlar kendi kontrolü dışında eklenip çıkarılmaktadır.
2. **Geçersiz yaşam döngüsü geçişleri:** İptal edilmiş *(CANCELLED)* bir siparişin kargoya verilmesi *(SHIPPED)* veya kargoya verilmiş bir siparişin tekrar `DRAFT` durumuna çekilmesi gibi iş açısından imkansız durumlar oluşur.

Bu kaosu önlemek için ilişkili nesneleri tek bir tutarlılık birimi altında toplarız. Bu yapıya **Aggregate** ve dış dünyaya açılan tek iletişim kapısına da **Aggregate Root** denir. `Order`, kendi `OrderLine` koleksiyonunun koruyucusudur ve `Customer` gibi başka bir `Aggregate Root` ile ise nesne referansı yerine yalnızca kimlik *(ID: `String customerId`)* üzerinden bağ kurar.

Siparişin yaşam döngüsünü kontrol altında tutmak için de **State Machine** *(Durum Makinesi)* yaklaşımını kullanırız. Java'da `enum` yapısının her bir sabitine izinli geçişleri *(allowed transitions)* tanımlayarak hangi durumdan hangi duruma geçilebileceğini açıkça modelleriz. Kural ihlali olduğunda ise genel bir `RuntimeException` yerine `InvalidStateTransitionException` veya `OrderNotModifiableException` gibi anlamlı **Domain Exception** tipleri fırlatırız.

### Repoda Nerede?

* `week04` içindeki `Order` sınıfı bir **Aggregate Root** olarak davranır:
  * `Customer` nesnesini doğrudan tutmaz, yalnızca `customerId` bilgisini saklar *(kimlik ile referans)*.
  * `lines` listesini dışarıya değiştirilebilir şekilde açmaz; ekleme/çıkarma yalnızca `addLine(...)` ve `removeLine(...)` üzerinden yapılır.
* `OrderStatus` `enum`'ı bir **State Machine** gibi çalışır:
  * `DRAFT` -> `{CONFIRMED, CANCELLED}`
  * `CONFIRMED` -> `{SHIPPED, CANCELLED}`
  * `SHIPPED` ve `CANCELLED` -> `EnumSet.noneOf(OrderStatus.class)` *(terminal durumlar)*
  * `canTransitionTo(...)`, `isTerminal()` ve `isModifiable()` metotlarıyla geçiş kurallarını merkezileştirir.
* `DomainException` taban sınıfından türeyen `InvalidStateTransitionException`, `OrderNotModifiableException` ve `IncompleteOrderException` sınıfları hatanın teknik değil **iş alanı bağlamını** *(ör. `orderId`, `from`, `to`)* taşır.

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **Garanti Edilmiş Tutarlılık *(Transactional Consistency)*:** Bir `Aggregate` içindeki tüm değişmez kurallar *(invariants)* tek bir giriş kapısından kontrol edilir.
- **Açık ve Okunabilir Yaşam Döngüsü:** Bir `Order`'ın hangi durumlardan geçebileceğini anlamak için onlarca `if-else` bloğu okumak yerine `OrderStatus` `enum`'ına bakmak yeterlidir.
- **Anlamlı Hata Yönetimi:** `Domain Exception` hiyerarşisi sayesinde üst katmanlar *(ör. HTTP API)* hatanın türünü anlayıp uygun durum koduna *(ör. `409 Conflict` veya `422 Unprocessable Entity`)* dönüştürebilir.
- **Gevşek Bağlılık *(Loose Coupling)*:** `Aggregate`'lerin birbirini yalnızca ID ile referanslaması bellek yükünü azaltır ve modüllerin ayrılmasını kolaylaştırır.

### Eksileri *(Cons)*
- **Aggregate Sınırını Yanlış Çizme Riski:** Çok büyük tasarlanan bir `Aggregate` *(örneğin `Customer` içine tüm `Order` listesini koymak)* gereksiz veri yüklemesine ve eşzamanlılık *(concurrency)* çakışmalarına yol açar.
- **Dolaylı Erişim Maliyeti:** `Order` üzerinden `Customer.companyName` bilgisine doğrudan `order.customer().companyName()` çağrısı ile ulaşılamaz; gerektiğinde ilgili repository'den ID ile ayrıca sorgulanmalıdır.
- **Çok Sayıda Exception Sınıfı:** Her kural ihlali için ayrı exception yazmak küçük projelerde sınıf kalabalığı yaratabilir.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **Devasa Aggregate *(God Aggregate)*:** Birbiriyle aynı anda değişmesi gerekmeyen tüm nesneleri tek bir `Aggregate` içine doldurmak. Örneğin bir müşterinin sadece adresi güncellenirken tüm geçmiş siparişlerinin de kilitlenmesine veya belleğe yüklenmesine neden olur.
- **Dağınık `if-else` Durum Kontrolleri:** Durum geçiş kurallarını `OrderStatus` veya `Order` yerine farklı servis metotlarına dağıtmak. Yeni bir durum eklendiğinde tüm kod tabanında eksik `if` koşulu aramak zorunda kalırsınız.
- **Genel `IllegalStateException` / `RuntimeException` Fırlatmak:** Hatanın hangi sipariş ve hangi durum geçişi nedeniyle oluştuğunu taşıyan özel tipler yerine düz metin mesajları fırlatmak, üst katmanlarda programatik hata yönetimini zorlaştırır.

---

## Öğrenciler İçin Düşündürücü Soru

> `Order` sınıfı `Customer` nesnesini doğrudan referanslamak yerine yalnızca `customerId` tutuyor. Peki bir rapor ekranında "Son 10 siparişin tutarı ve müşteri şirket adı" birlikte gösterilmek istendiğinde bu tasarım bir sorun yaratır mı? Bu ihtiyacı `Aggregate` sınırlarını bozmadan nasıl çözersiniz?

---

## Kaynaklar

1. **Makale:** Martin Fowler — *DDD Aggregate*  
   https://martinfowler.com/bliki/DDD_Aggregate.html
2. **Kitap:** Vaughn Vernon — *Implementing Domain-Driven Design* (Addison-Wesley, 2013) — *Aggregates* *(özellikle "Design Small Aggregates" ve "Reference Other Aggregates by Identity" kuralları)*.
3. **Kitap:** Eric Evans — *Domain-Driven Design: Tackling Complexity in the Heart of Software* (Addison-Wesley, 2003) — *Aggregates* bölümü.
4. **Repo İçi İlgili Notlar:**
   - [Bölüm 04: Aggregate Sınırları, State Machine ve Domain Exception'lar](../../java-chapter-04.md)
