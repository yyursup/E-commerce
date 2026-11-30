# E-commerce UI Test Automation (`automation-tests`)

Bộ kiểm thử giao diện tự động độc lập, viết bằng **Playwright + TypeScript**, bao phủ 5 luồng nghiệp vụ chính trên cả 3 cổng frontend: Buyer, Seller và Admin.

Bộ test chạy hoàn toàn trên giao diện với **API được giả lập** (`page.route` chặn mọi request `/api/v1/...`), nên **không cần chạy Backend, PostgreSQL, Redis hay MinIO**. Toàn bộ cấu hình, phụ thuộc và kịch bản nằm trong thư mục này; không sửa mã nguồn của `ecommerce`, `ecommerce-fe`, `ecommerce-seller-fe` hay `ecommerce-admin-fe`.

---

## 1. Cấu trúc thư mục

```text
automation-tests/
├── package.json                                  # Playwright, TypeScript và các script chạy test
├── tsconfig.json                                 # Cấu hình TypeScript
├── playwright.config.ts                          # Cấu hình Playwright, tự khởi động 3 Vite dev server
├── fixtures/
│   ├── test-data.ts                              # Dữ liệu mẫu: tài khoản, sản phẩm, đơn hàng, báo cáo...
│   └── api-mocks.ts                              # Giả lập API (xác thực, sản phẩm, giỏ hàng, ví, escrow, đơn hàng...)
└── tests/
    ├── flow-1-seller-onboarding.spec.ts          # Flow 1: eKYC và đăng ký bán hàng (TC1.1, TC1.2)
    ├── flow-2-commercial-trading-escrow.spec.ts  # Flow 2: giao dịch thương mại và escrow (TC2.1, TC2.2)
    ├── flow-3-trust-safety-moderation.spec.ts    # Flow 3: báo cáo vi phạm và kiểm duyệt (TC3.1, TC3.2)
    ├── flow-4-ai-conversational-support.spec.ts  # Flow 4: trợ lý AI và hỗ trợ trực tuyến (TC4.1, TC4.2)
    └── flow-5-commercial-analytics.spec.ts       # Flow 5: thống kê, báo cáo đa vai trò (TC5.1, TC5.2)
```

Tổng cộng **5 flow, 10 test case** (TC1.1 đến TC5.2), tương ứng 5 luồng trong Report 3.

---

## 2. Cổng chạy test

Playwright tự khởi động 3 Vite dev server **riêng cho test** từ mã nguồn của 3 frontend. Các cổng này khác với cổng chạy ứng dụng thật (3000, 3001, 3002) nên có thể chạy test song song với môi trường phát triển.

| Cổng | Frontend | Thư mục |
|---|---|---|
| 3100 | Buyer (cổng mặc định của `baseURL`) | `ecommerce-fe/` |
| 3101 | Seller | `ecommerce-seller-fe/` |
| 3102 | Admin | `ecommerce-admin-fe/` |

Cả ba dùng `--strictPort` và `reuseExistingServer: false`, vì vậy **cổng 3100, 3101, 3102 phải đang trống** khi chạy test.

---

## 3. Cài đặt

1. Cài `node_modules` cho 3 frontend (nếu chưa có), chạy từ thư mục gốc `E-commerce/`:
   ```bash
   cd ecommerce-fe && npm install
   cd ../ecommerce-seller-fe && npm install
   cd ../ecommerce-admin-fe && npm install
   ```
2. Cài Playwright cho bộ test:
   ```bash
   cd ../automation-tests
   npm install
   ```
3. Trình duyệt: cấu hình mặc định dùng **Google Chrome đã cài trên máy** (`channel: 'chrome'`). Nếu máy không có Chrome, chạy `npx playwright install chromium` rồi đặt biến môi trường `PLAYWRIGHT_CHANNEL=chromium`.

---

## 4. Chạy test

Chạy trong thư mục `automation-tests/`:

| Lệnh | Tác dụng |
|---|---|
| `npm test` | Chạy toàn bộ 10 test case (headless) |
| `npm run test:headed` | Chạy có hiển thị trình duyệt |
| `npm run test:ui` | Mở Playwright UI Mode |
| `npm run test:flow1` | Chỉ Flow 1: Seller Onboarding |
| `npm run test:flow2` | Chỉ Flow 2: Commercial Trading & Escrow |
| `npm run test:flow3` | Chỉ Flow 3: Trust, Safety & Moderation |
| `npm run test:flow4` | Chỉ Flow 4: AI Conversational Support |
| `npm run test:flow5` | Chỉ Flow 5: Commercial Analytics |
| `npm run report` | Mở báo cáo HTML của lần chạy gần nhất |

### Tham số cấu hình

- `SLOW_MO`: độ trễ giữa các thao tác, tính bằng mili giây (mặc định `150`, đặt `0` để chạy nhanh nhất). Ví dụ: `SLOW_MO=0 npm test`.
- `PLAYWRIGHT_CHANNEL`: kênh trình duyệt (mặc định `chrome`).
- `BUYER_BASE_URL`: ghi đè `baseURL` (mặc định `http://localhost:3100`).

Các thiết lập cố định: 1 worker, chạy tuần tự (`fullyParallel: false`), timeout mỗi test 45 giây, kích thước cửa sổ 1280×800; trace chỉ giữ lại khi test thất bại, ảnh chụp màn hình chỉ chụp khi thất bại, thử lại 1 lần khi chạy trên CI.

---

## 5. Kết quả

- Báo cáo HTML: `playwright-report/index.html`
- Kết quả dạng JSON: `test-results/results.json`
- Trace và ảnh khi test thất bại: `test-results/`
