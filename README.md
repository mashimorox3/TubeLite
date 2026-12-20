# TubeLite

Ứng dụng xem YouTube Native siêu mượt, không quảng cáo, tiết kiệm pin tối đa cho Android (Kotlin + Jetpack Compose + Media3 ExoPlayer + NewPipeExtractor) — không cần đăng nhập tài khoản Google.

## Tính năng chính
- **Trình phát Native Media3 ExoPlayer 60fps:** Ưu tiên giải mã phần cứng H.264 / VP9 (tránh AV1 chạy CPU), OkHttp HTTP/2 + chia chunk Range 4MB chống bóp băng thông.
- **Phát nhạc nền khi tắt màn hình (`MediaSessionService`):** Hiển thị điều khiển trên màn hình khóa & thanh thông báo; tự động tắt track Video khi khóa màn hình giúp tiết kiệm ~80% pin và 90% 4G.
- **Lịch sử xem & Nhớ chính xác vị trí đang xem:** Tự động lưu tiến độ xem cục bộ (không cần tài khoản), mở lại xem tiếp đúng giây cũ.
- **Danh sách Kênh yêu thích:** Theo dõi kênh và tổng hợp video mới nhất hoàn toàn cục bộ.
- **Tải video & âm thanh xem Offline:** Tải MP4 (tự ghép hình + tiếng 720p/1080p bằng `MediaMuxer`) hoặc chỉ âm thanh M4A.
- **Fullscreen thông minh & Mini-Player vuốt để tắt:** Video dọc tự full màn hình đứng, video ngang tự full màn hình ngang; vuốt trái/phải thanh Mini-Player để dọn sạch video đang phát.
- **Cập nhật OTA tự động:** Hỗ trợ cập nhật trực tiếp từ GitHub Releases (`mashimorox3/TubeLite`) hoặc qua Wi-Fi LAN.

## Tải cài đặt
Tải file `TubeLite-v*.apk` mới nhất trong mục **Releases**.
