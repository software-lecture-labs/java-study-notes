---
id: SC-0005
title: Yazılım Mimarilerinde Trade-Off ve Bağımlılık Yönü
category: Software Architecture
tags:
  - software-architecture
  - trade-off
  - coupling-cohesion
  - layered-architecture
  - hexagonal-architecture
  - modular-monolith
  - microservices
related_chapters:
  - java-chapter-06.md
---

# Yazılım Mimarilerinde Trade-Off ve Bağımlılık Yönü

- **Category:** Software Architecture
- **Tags:** `software-architecture` `trade-off` `coupling-cohesion` `layered-architecture` `hexagonal-architecture` `modular-monolith` `microservices`

---

## Hikaye

Yeni bir projeye başlayan yazılım ekibinin ilk toplantısında sıkça şu soru duyulur: *"En iyi mimari hangisi? Mikroservis mi yapalım, Clean Architecture mı kuralım?"* Oysa yazılım mimarisi, mutlak "doğru"yu bulma yarışı değil, **sonradan değiştirilmesi pahalı kararları bağlama *(context)* göre yönetme sanatıdır**. Her mimari bir problemi çözerken başka bir maliyeti *(trade-off)* beraberinde getirir.

Örneğin küçük bir ekiple klasik **katmanlı mimari** *(Layered Architecture)* kurduğunuzda UI -> Business -> Data Access -> Database akışını herkes hızlıca anlar ve üretime geçer. Ancak zamanla iki sorun belirir:

1. Bir özellik eklemek *(örneğin siparişe not eklemek)* tüm katmanlara dokunmayı gerektirir.
2. İş mantığı *(domain)* doğrudan veritabanı katmanına bağımlı olduğu için, veritabanı olmadan iş kurallarını test etmek zorlaşır.

[Domain katmanındaki iş kurallarını ele aldığımız hikayede](SC-0001-domain-katmanindaki-is-kurallari.md) gördüğümüz gibi iş mantığını korumak istiyorsak bağımlılık yönünü tersine çevirmemiz gerekir. **Hexagonal Architecture** *(Ports & Adapters)* ve **Clean Architecture** yaklaşımları tam olarak bunu yapar: Alan modelini merkeze koyar; HTTP, JDBC veya dış API gibi altyapı detaylarını dış halkalara iter ve merkezin dışarıyı bilmemesini sağlar.

Peki ölçek büyüdüğünde hemen **Mikroservis** *(Microservices)* mimarisine mi geçilmelidir? Eğer sınırları *(bounded context)* henüz netleşmemiş bir sistemi ilk günden ağ sınırlarıyla parçalarsak, elinizde hem monolitin karmaşıklığı hem de dağıtık sistemlerin ağ/izleme maliyetini taşıyan bir **Distributed Monolith** kalır. Bu nedenle modern projelerde sıklıkla önce **Modular Monolith** ile sınırları kod ve paket düzeyinde oturtmak, gerçekten ihtiyaç duyulan modülleri daha sonra ayırmak tercih edilir.

### Repoda Nerede?

* `java-chapter-06.md` mimari seçimleri **coupling**, **cohesion**, **test edilebilirlik**, **operasyonel maliyet** ve **bilişsel yük *(cognitive load)*** ölçütleriyle karşılaştırır.
* `docs/adr/ADR-0003.md` ve `week09` sonrası yapı, bu derslerdeki pratik tercihi gösterir: `sales` modülü içinde **package-by-feature** ve katman paketleri (`domain`, `api`, `application`, `persistence`, `rest`) kullanılır; `domain` paketi diğer katmanlara bağımlı değildir ve bu yön **ArchUnit** testleriyle korunur.

---

## Neden Seçeriz? Artıları ve Eksileri

### Artıları *(Pros)*
- **Bilinçli Karar Alma:** Mimari seçimi popülerliğe göre değil ekip büyüklüğü, değişim sıklığı ve operasyonel kapasiteye göre yapmayı sağlar.
- **Yüksek Test Edilebilirlik *(Hexagonal / Clean / Modular Monolith)*:** Bağımlılık yönü merkeze doğru olduğunda, iş kuralları veritabanı ve web sunucusu gibi pahalı ortamları ayağa kaldırılmadan test edilir.
- **Düşük Bilişsel Yük *(Modular Monolith)*:** Tek bir dağıtım birimi *(deployment unit)* içinde temiz modül sınırları kurarak ağ karmaşıklığı olmadan düzenli büyüme sağlar.

### Eksileri *(Cons)*
- **Soyutlama Maliyeti *(Hexagonal / Clean)*:** Port arayüzleri, adaptörler ve katmanlar arası mapper sınıfları küçük CRUD projelerinde gereksiz kalabalık yaratabilir.
- **Dağıtık Sistem Karmaşıklığı *(Microservices)*:** Bağımsız dağıtım ve ölçekleme özgürlüğü kazanılırken, dağıtık transaction *(eventual consistency)*, ağ gecikmeleri *(network latency)*, log izleme *(observability)* ve versiyonlama maliyetleri ciddi oranda artar.
- **Yüksek Katman Geçiş Maliyeti *(Layered)*:** Katmanların sadece bir alt katmana passthrough yaptığı durumlarda gereksiz aktarım kodu birikir.

---

## Kaçınılması Gereken Durum veya Durumlar *(Anti-Pattern)*

- **Sinkhole Anti-Pattern *(Katmanlı Mimari)*:** İsteklerin katmanlardan geçerken hiçbir iş mantığı çalıştırmadan sadece alt katmanı çağırmasıdır. Katmanların %20'sinden fazlası yalnızca aktarım yapıyorsa mimaride gereksiz katman yükü var demektir.
- **Distributed Monolith:** Mikroservis yaptığını düşünürken servislerin aynı veritabanını paylaşması veya tek bir iş değişikliği için 4-5 servisin aynı anda deploy edilmek zorunda kalmasıdır.
- **Resume-Driven Development:** Projenin gerçek ihtiyacı yokken sırf popüler olduğu için mikroservis, Kafka veya karmaşık mimariler seçmek.

---

## Öğrenciler İçin Düşündürücü Soru

> 4 kişilik bir ekiple yeni bir e-ticaret projesi başlatıyorsunuz ve ilk 6 ayda ürün gereksinimlerinin sıkça değişmesi bekleniyor. **Layered**, **Modular Monolith** ve **Microservices** seçeneklerinden hangisini seçerdiniz? Seçiminizi *coupling*, *operasyonel maliyet* ve *bilişsel yük* ölçütleriyle nasıl savunurdunuz?

---

## Kaynaklar

1. **Makale:** Martin Fowler — *Monolith First*  
   https://martinfowler.com/bliki/MonolithFirst.html
2. **Kitap:** Mark Richards & Neal Ford — *Fundamentals of Software Architecture* (O'Reilly, 2020) — *Architectural Characteristics, Coupling, Layered & Modular Monolith*.
3. **Repo İçi İlgili Notlar:**
   - [Bölüm 06: Yazılım Mimarileri Üzerine Yardımcı Notlar](../../java-chapter-06.md)
   - [ADR-0003: Modül ve Paket Bağımlılıklarının Yönü](../adr/ADR-0003.md)
