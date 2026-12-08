---
id: SC-0002
title: Value Object ve Money Tasarımı
category: Domain Modeling
tags:
  - ddd
  - value-object
  - money-pattern
  - immutability
  - record
  - bigdecimal
  - primitive-obsession
related_chapters:
  - java-chapter-02.md
  - java-chapter-03.md
---

# Value Object ve Money Tasarımı

- **Category:** Domain Modeling
- **Tags:** `ddd` `value-object` `money-pattern` `immutability` `record` `bigdecimal` `primitive-obsession`

---

## Hikaye

Finansal işlemler içeren bir sipariş sistemi geliştirdiğinizi düşünün. İlk akla gelen yaklaşım ürün fiyatını `double price` veya en iyi ihtimalle `BigDecimal amount` olarak tutmaktır. İlk günlerde her şey sorunsuz görünür; ancak kısa süre içinde iki sessiz felaket kapıyı çalar:

1. **Kayan nokta *(floating-point)* yuvarlama hataları:** `0.1 + 0.2` işleminin sonucu `0.30000000000000004` çıkar. Kuruş farkları ay sonu mutabakatında *(reconciliation)* büyük sorunlara yol açar.
2. **Birim belirsizliği:** Bir metoda `100.00` gönderildiğinde bunun `TRY` mi yoksa `USD` mi olduğu bilinmez. Sistemin bir yerinde yanlışlıkla `100 TRY` ile `50 USD` toplanıp `150` bulunur.

Bu problemi çözmek için parayı ilkel bir sayı türü olarak değil, kendi kurallarına sahip bir **Value Object** *(Değer Nesnesi)* olarak modelleriz. `Value Object`, kimliği *(identity)* olmayan, yalnızca taşıdığı değerlerle tanımlanan ve **değişmez** *(immutable)* bir nesnedir. İki adet `Money(100, TRY)` nesnesi birbirinin tamamen aynısıdır; tıpkı cüzdandaki iki adet 100 TL banknot gibi hangisinin hangisi olduğunun bir önemi yoktur.

Java'da `record` yapısı bu tasarım için biçilmiş kaftandır. `Money` record'u tutarı (`BigDecimal`) ve para birimini (`Currency`) tek bir çatı altında toplar; `plus`, `minus`, `times`, `discountedBy` gibi işlemleri yaparken para birimlerinin uyuşup uyuşmadığını denetler ve her işlem sonucunda mevcut nesneyi değiştirmek yerine **yeni** bir `Money` örneği döndürür.

### Repoda Nerede?

* `week03` içindeki `Money` record'u `BigDecimal` ve `Currency` alanlarını kapsüller:
  * **Compact constructor** içinde `null` kontrolü yapar ve `setScale(..., RoundingMode.HALF_UP)` ile kuruş hassasiyetini sabitler.
  * `Money.tl("100")` gibi **static factory** metotlarıyla güvenli oluşturma sağlar (`new BigDecimal(0.1)` tuzağını engeller).
  * `plus(Money other)` ve `minus(Money other)` metotlarında `requireSameCurrency` kontrolü yaparak farklı para birimlerinin toplanmasını engeller.
  * `discountedBy(BigDecimal rate)` metodunda indirim oranının `[0, 1]` aralığında olmasını zorunlu kılar.

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **Tip Güvenliği *(Type Safety)*:** `BigDecimal` yerine `Money` kullanmak, metoda yanlışlıkla bir miktar *(quantity)* veya oran *(rate)* gönderilmesini derleme zamanında *(compile time)* engeller.
- **Değişmezlik *(Immutability)* ve Yan Etki Muafiyeti *(Side-Effect Free)*:** `Money` nesnesi oluşturulduktan sonra değiştirilemez; çok iş parçacıklı *(multithreaded)* ortamlarda güvenli bir şekilde paylaşılır.
- **Doğal Eşitlik *(Structural Equality)*:** `record` sayesinde `equals` ve `hash Code` alan değerlerine göre otomatik üretilir; iki `100.00 TRY` nesnesi her zaman eşittir.
- **Kendi Kendini Doğrulama *(Self-Validation)*:** Geçersiz bir `Money` nesnesi *(örneğin `null` tutarlı veya geçersiz indirim oranlı)* bellekte hiçbir zaman oluşturulamaz.

### Eksileri *(Cons)*
- **Sınıf Sayısında Artış:** `Money`, `Address`, `OrderId`, `CustomerId` gibi her kavram için ayrı tip tanımlamak projedeki dosya sayısını artırır.
- **Serileştirme ve ORM Maliyeti:** Veritabanı *(JDBC/JPA)* veya JSON katmanında tek bir sütun yerine iki sütuna *(amount + currency)* eşleme *(mapping)* yapmak ekstra kod gerektirir.
- **Küçük CRUD Projelerinde Fazlalık Hissi:** Hiçbir iş kuralı veya birim dönüşümü barındırmayan çok basit uygulamalarda gereksiz soyutlama gibi görünebilir.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **İlkel Takıntı *(Primitive Obsession)*:** Para, e-posta, telefon numarası, kimlik numarası gibi alan kavramlarını kendi tipleri yerine sürekli `String`, `int`, `double` veya çıplak `BigDecimal` ile temsil etmek. Bu durum doğrulama kodlarının tüm projeye kopyala-yapıştır yapılmasına yol açar.
- **`new BigDecimal(double)` Tuzağı:** `BigDecimal` kullanırken bile `new BigDecimal(0.1)` yazmak, `double`'ın hassasiyet hatasını doğrudan `BigDecimal` içine taşır. `String` tabanlı kurucu *(ör. `new BigDecimal("0.1")`)` veya `BigDecimal.valueOf(...)` tercih edilmelidir *(Yeni sürüm veya standartlarda değişiklik varsa buna göre uyarlama yapılmalıdır)*
- **Setter Eklemek:** Bir `Value Object` sınıfına `setAmount(...)` gibi değiştirici *(mutator)* metotlar koymak, onun `Map` anahtarı veya `Set` elemanı olarak kullanıldığında bozulmasına yol açar.

---

## Öğrenciler İçin Düşündürücü Soru

> `Money` bir **Value Object** iken `Order` bir **Entity**'dir. İki `Order` nesnesinin tüm alanları *(müşteri, tarih, satırlar)* birebir aynı olsa bile onları "aynı sipariş" olarak kabul eder misiniz? `Entity` ve `Value Object` arasındaki eşitlik *(equality)* farkını bu örnek üzerinden nasıl açıklarsınız?

---

## Kaynaklar

1. **Makale:** Martin Fowler — *Value Object*  
   https://martinfowler.com/bliki/ValueObject.html
2. **Kitap:** Martin Fowler — *Patterns of Enterprise Application Architecture* (Addison-Wesley, 2002) — *Money Pattern* bölümü.
3. **Kitap:** Eric Evans — *Domain-Driven Design: Tackling Complexity in the Heart of Software* (Addison-Wesley, 2003) — *Value Objects* bölümü.
4. **Repo İçi İlgili Notlar:**
   - [Bölüm 02: Git Pratikleri, Anemik Model ve Record'lar](../../java-chapter-02.md)
   - [Bölüm 03: Money Value Object ve Rich Entity Tasarımı](../../java-chapter-03.md)
