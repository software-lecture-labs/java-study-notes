---
id: SC-0007
title: Strategy, Specification, Repository ve Mapper Desenleri
category: Tactical Design Patterns
tags:
  - strategy-pattern
  - specification-pattern
  - repository-pattern
  - mapper
  - dto
  - ddd
  - separation-of-concerns
related_chapters:
  - java-chapter-08.md
---

# Strategy, Specification, Repository ve Mapper Desenleri

- **Category:** Tactical Design Patterns
- **Tags:** `strategy-pattern` `specification-pattern` `repository-pattern` `mapper` `dto` `ddd` `separation-of-concerns`

---

## Hikaye

[Domain katmanındaki iş kurallarını incelediğimiz hikayede](SC-0001-domain-katmanindaki-is-kurallari.md) `Order` sınıfına kendi kurallarını koruması için davranışlar eklemiştik. Ancak sistem büyüdükçe her şeyi `Order` sınıfının içine koymak da yeni sorunlar doğurur:

1. **Değişen İndirim Kuralları:** Bugün hacme göre indirim yapıyoruz, yarın müşteri segmentine *(Silver/Gold)* veya bayram kampanyasına göre indirim yapabiliriz. Her yeni kampanyada `Order` sınıfını açıp `if-else` eklemek ya da değiştirmek **Open-Closed Principle** *(OCP)* ihlalidir.
2. **Patlayan Sorgu Metotları:** İş birimi *"Onaylanmış ve toplam tutarı 1000 TL üzerindeki siparişleri getir"* veya *"Almanya'ya giden ama henüz kargolanmamış siparişleri bul"* dediğinde, `OrderRepository` içine `findConfirmedAbove1000()`, `findFranceUnshipped()` gibi onlarca özel metot eklemek zorunda kalırız.
3. **Sızan Domain Nesneleri:** `Order` nesnesini veritabanından nasıl okuyacağımız ve dış dünyaya *(API/UI)* hangi alanları göstereceğimiz birbirine karışırsa, domain modelinde yapılan en ufak değişiklik dış sözleşmeleri *(contract)* kırar.

Bu dört problemi dört taktiksel desenle birbirinden ayırabiliriz.

- **Strategy (`DiscountPolicy`):** Değişken algoritmayı *(indirim hesabını)* `Order` tanımı dışına çıkarır ve bir `@FunctionalInterface` arkasına gizler. `Order`, indirimin *nasıl* hesaplandığını bilmez ve yalnızca kendisine verilen stratejiyi uygular.
- **Specification (`Specification<T>`):** Seçim kurallarını `and`, `or`, `not` ile birleştirilebilen bağımsız birer nesneye dönüştürür. Böylece `OrderRepository.findAll(Specification<Order>)` tek bir metotla sınırsız sorgu kombinasyonunu karşılayabilir.
- **Repository (`OrderRepository`):** Domain katmanına koleksiyon benzeri bir arayüz sunar. Ayrıca verinin bellekte mi (`InMemoryOrderRepository`) yoksa veritabanında mı ya da farklı bir depolama alanında mı saklandığını gizler.
- **Mapper (`OrderMapper`):** `Order` gibi zengin domain nesnelerini dış dünyanın beklediği düz **DTO** *(Data Transfer Object)* `record`'larına (`OrderSummary`, `CustomerRevenue`) dönüştürür.

### Repoda Nerede?

* `week08-step4-mappers` içinde bu dört desen yan yana çalışır:
  * `DiscountPolicy` (`@FunctionalInterface`), `VolumeDiscountPolicy` ve `CustomerTier` `enum`'ı farklı indirim stratejilerini uygular; istenirse lambda ile anlık kural da geçilebilir.
  * `Specification<T>` ve `OrderSpecifications` kuralları veri haline getirip `and()`, `or()`, `not()` ile birleştirir.
  * `OrderRepository` arayüzü ve `InMemoryOrderRepository` sınıfı `Specification<Order>` kabul eden `findAll(...)` ve `OrderNotFoundException` fırlatan `getById(...)` sözleşmesini uygular.
  * `application` paketindeki `OrderMapper`, `domain.Order` nesnesini `api.OrderSummary` ve `api.CustomerRevenue` `record`'larına çevirir; böylece `api` paketi `domain` paketini hiç görmez.

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **Değişime Açık, Değişikliğe Kapalı *(Open-Closed)*:** Yeni bir indirim politikası veya filtre kuralı eklemek mevcut `Order` ya da `OrderRepository` kodunu değiştirmez.
- **Birleştirilebilir İş Kuralları *(Composable Rules)*:** `Specification` sayesinde küçük ve test edilebilir kuralları (`isConfirmed.and(forCountry("France"))`) çalışma zamanında *(runtime)* birleştirebiliriz.
- **Katman İzolasyonu:** `Repository` türevleri veritabanını domain'den gizler. `Mapper` enstrümanları da domain'i dış API sözleşmesinden korur.
- **Kolay Test Edilebilirlik:** `InMemoryOrderRepository` ile sisteme veritabanı kurmadan tüm uygulama senaryolarını çok kısa süre içerisinde test edebiliriz.

### Eksileri *(Cons)*
- **Artan Sınıf ve Arayüz Sayısı:** Küçük bir uygulamada her dönüşüm için `Mapper`, her filtre için `Specification` yazmak gereksiz kod kalabalığı *(boilerplate)* yaratabilir.
- **In-Memory vs SQL Specification Farkı:** `Specification.isSatisfiedBy(Order)` bellekte harika çalışır fakat milyonlarca satırlık bir veritabanında tüm kayıtları belleğe çekip filtreleme yolunu da açar. Bunun yerine SQL ifadesine `WHERE` cümlesi eklemek daha az maliyetlidir.
- **Mapper Bakım Maliyeti:** `Order` sınıfına yeni bir alan eklendiğinde ilgili tüm `Mapper` ve `DTO` sınıflarının da güncellenmesi gerekir.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **Repository İçinde `findByXAndYOrZ` Şişmesi:** `Specification` veya özelleşmiş sorgu nesnesi kullanmak yerine repository arayüzüne her yeni filtre ihtiyacı için ayrı metot eklemek.
- **Domain Entity'yi Doğrudan API'den Dönmek:** `OrderMapper` kullanmadan `Order` nesnesini doğrudan REST cevabı olarak serileştirmek. Bu durum hem iç alanların dışarı sızmasına hem de domain'deki bir yeniden adlandırmanın API istemcilerini kırmasına yol açar.
- **Repository İçine İş Mantığı Yazmak:** İndirim hesaplama veya sipariş onaylama kurallarını `OrderRepository` içine koymak sorumlulukların karışmasına neden olur.

---

## Öğrenciler İçin Düşündürücü Soru

> `InMemoryOrderRepository` içinde `findAll(Specification<Order> spec)` metodu listedeki tüm siparişleri `stream().filter(spec::isSatisfiedBy)` çağrısı ile dolaşıyor. İlerleyen zamanlarda `JdbcOrderRepository` veya `JpaOrderRepository` enstrümanlarını yazdığınızda bu `Specification` yapısını veritabanı sorgusuna *(SQL `WHERE`)* nasıl uyarlarsınız, yoksa sorgu tarafı için ayrı bir yaklaşım mı *(ör. CQRS / Read Model)* tercih edersiniz?

---

## Kaynaklar

1. **Katalog:** Martin Fowler — *Repository* *(Patterns of Enterprise Application Architecture)*  
   https://martinfowler.com/eaaCatalog/repository.html
2. **Makale:** Eric Evans & Martin Fowler — *Specifications*  
   https://martinfowler.com/apsupp/spec.pdf
3. **Kitap:** Erich Gamma, Richard Helm, Ralph Johnson, John Vlissides — *Design Patterns: Elements of Reusable Object-Oriented Software* (Addison-Wesley, 1994) — *Strategy* bölümü.
4. **Repo İçi İlgili Notlar:**
   - [Bölüm 08: Strategy, Specification, Repository ve Mapper kavramları](../../java-chapter-08.md)
