---
id: SC-0004
title: Optional ve Stream API ile Sorgu Tasarımı
category: Functional & Query Design
tags:
  - optional
  - stream-api
  - collectors
  - query-design
  - null-safety
  - lazy-evaluation
related_chapters:
  - java-chapter-05.md
---

# Optional ve Stream API ile Sorgu Tasarımı

- **Category:** Functional & Query Design
- **Tags:** `optional` `stream-api` `collectors` `query-design` `null-safety` `lazy-evaluation`

---

## Hikaye

[Aggregate sınırlarını incelediğimiz hikayede](SC-0003-aggregate-sinirlari-ve-state-machine.md) `Customer` sınıfının içinde `List<Order>` olarak tutmamaya karar vermiştik. Çünkü bir müşterinin siparişleri onun kimlik verisi değil, bir **sorgu *(query)*** sonucudur. Peki "Bu müşterinin siparişlerini getir", "105 numaralı siparişi bul" ya da "durumlarına göre sipariş sayısını raporla" gibi ihtiyaçları nasıl karşılarız?

Klasik yaklaşımda `findById(105)` metodu sipariş yoksa `null` döner; raporlama için ise iç içe `for` döngüleri, geçici `HashMap`'ler ve `if (order != null)` kontrolleri yazılır. Sonuç: İlk unutulan `null` kontrolünde `NullPointerException` *(NPE)* ve okunması güç, yan etkilere açık döngü yığınları.

Bunu önlemek için iki güçlü Java enstrümanını bir arada kullanabiliriz:

1. **Optional:** Bir metot her zaman değer döndürmeyecekse dönüş tipini `Optional<Order>` yaparız. Bu imza çağıran tarafa açık bir mesaj verir: *"Buradan değer dönmeyebilir, `orElse`, `orElseThrow` veya `map` ile durumu ele al."* `Optional` dönen bir metot asla `null` döndürmez.
2. **Bildirimsel *(Declarative)* Sorgular İçin `Stream API`:** `for` döngüsüyle "nasıl" gezileceğini anlatmak yerine, `filter`, `map`, `sorted` ve `collect` ile "ne" istediğimizi tanımlarız. Üstelik ara işlemler **lazy *(tembel)*** çalışır; yani terminal işlemi (`toList()`, `reduce()`, `collect()`) çağrılana kadar veri üzerinde gereksiz yere dolaşılmaz.

### Repoda Nerede?

* `week05` içindeki `OrderBook` sınıfı bu iki yaklaşımın temiz bir vitrinidir:
  * `findById(int orderId)` metodu `Optional<Order>` döner; `getById(int orderId)` ise `findById(...).orElseThrow(() -> new OrderNotFoundException(orderId))` ile bulunamayan kaydı domain exception'a çevirir.
  * `Customer.contactName()` ve `Order.shippedDate()` alanları da isteğe bağlı değerleri `Optional` ile ifade eder.
  * `countByStatus()` metodu `Collectors.groupingBy(Order::status, () -> new EnumMap<>(OrderStatus.class), Collectors.counting())` ile tek bir akışta `EnumMap` üretir.
  * `revenueByCustomer()` ve `totalRevenue()` metotları iptal edilen siparişleri filtreleyip `Money::plus` ile `reduce` ederek toplam ciroyu hesaplar.

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **Açık API Sözleşmesi:** `Optional<T>` dönüş tipi, çağıran geliştiriciyi olası yokluk *(absence)* durumunu ele almaya zorlar ve buna bağlı olarak sessiz `null` hatalarını azaltır.
- **Okunabilir ve Akıcı Veri İşleme:** `filter` -> `map` -> `collect` zinciri, yapılmak istenen şey için karmaşık döngü kullanımını ortadan kaldırır.
- **Yan Etkisiz *(Side-Effect Free)* Dönüşüm:** Orijinal `orders` listesini değiştirmeden yeni listeler, özet map'ler veya istatistikler üretir.
- **Lazy Değerlendirme Avantajı:** `findFirst()` veya `limit(3)` gibi kısa devre *(short-circuit)* işlemler sayesinde tüm koleksiyonu taramadan sonuç alınabilir.

### Eksileri *(Cons)*
- **Hata Ayıklama *(Debugging)* Zorluğu:** Uzun stream zincirlerinde ara adımlara breakpoint koymak klasik `for` döngüsüne göre daha zahmetlidir.
- **Performans ve Bellek Maliyeti:** Çok küçük koleksiyonlarda veya sık çağrılan sıcak döngülerde *(hot loops)* `Stream` ve `Optional` nesnesi oluşturmak ekstra bellek tahsisi *(allocation)* getirir.
- **Kontrolsüz `Optional.get()` Kullanımı:** `isPresent()` kontrolü olmadan `.get()` çağırmak, `NullPointerException` yerine `NoSuchElementException` almaktan başka bir işe yaramaz.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **Alan *(Field)* veya Metot Parametresi Olarak `Optional` Kullanmak:** `Optional` yalnızca **dönüş tipi *(return type)*** olarak tasarlanmıştır. Sınıf alanlarında (`private Optional<String> name;`) veya metot parametrelerinde kullanmak serileştirme sorunlarına ve gereksiz sarmalamaya *(wrapping)* yol açar. Bunun yerine alan içerde `nullable` tutulup `getter` metodunda `Optional.ofNullable(...)` dönülmelidir *(bkz. `Order.shippedDate()`)*.
- **Stream İçinde Dış Listeyi Değiştirmek *(Side-Effect in `forEach`)*:** `stream().filter(...).forEach(x -> externalList.add(x))` yazmak yerine `toList()` veya `collect(...)` kullanılmalıdır.
- **Tek Kullanımlık Stream'i Tekrar Kullanmaya Çalışmak:** Bir `Stream` terminal işlemle tüketildikten sonra yeniden kullanılamaz; ikinci çağrıda `IllegalStateException` fırlatır.

---

## Öğrenciler İçin Düşündürücü Soru

> `OrderBook` sınıfında hem `Optional<Order> findById(int orderId)` hem de `Order getById(int orderId)` metotları bulunuyor. Bir REST API controller'ında veya uygulama servisinde hangi durumda `findById`'ı, hangi durumda `getById`'ı tercih edersiniz? Ayrıca `orElse(...)` ile `orElseGet(...)` arasındaki performans farkı ne zaman kritik hale gelir?

---

## Kaynaklar

1. **Resmi Dokümantasyon:** Oracle Java 21 API — *Class `Optional<T>`*  
   https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/Optional.html
2. **Kitap:** Joshua Bloch — *Effective Java* (3rd Edition, Addison-Wesley, 2018) — *Item 55: Return optionals judiciously* ve *Item 45–47: Streams*.
3. **Repo İçi İlgili Notlar:**
   - [Bölüm 05: Optional, Stream API ve Sorgu Tasarımı](../../java-chapter-05.md)
