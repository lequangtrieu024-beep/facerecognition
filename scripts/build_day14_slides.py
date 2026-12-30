"""Generate the Day 14 presentation slide deck (docs/FaceRecognition_Presentation.pptx)."""
from pathlib import Path
from pptx import Presentation
from pptx.dml.color import RGBColor
from pptx.enum.shapes import MSO_SHAPE
from pptx.enum.text import PP_ALIGN, MSO_ANCHOR
from pptx.util import Inches, Pt

ROOT = Path(__file__).resolve().parent.parent
EVAL_DIR = ROOT / "docs" / "eval"
OUT_PATH = ROOT / "docs" / "FaceRecognition_Presentation.pptx"

# Palette
NAVY = RGBColor(0x0F, 0x17, 0x2A)
SLATE_DARK = RGBColor(0x1E, 0x29, 0x3B)
SLATE_TEXT = RGBColor(0x33, 0x41, 0x55)
SLATE_MUTED = RGBColor(0x64, 0x74, 0x8B)
BG_LIGHT = RGBColor(0xF8, 0xFA, 0xFC)
WHITE = RGBColor(0xFF, 0xFF, 0xFF)
CARD_BORDER = RGBColor(0xCB, 0xD5, 0xE1)
BLUE = RGBColor(0x25, 0x63, 0xEB)
SKY = RGBColor(0x38, 0xBD, 0xF8)
GREEN = RGBColor(0x16, 0xA3, 0x4A)
GREEN_BG = RGBColor(0xDC, 0xFC, 0xE7)
AMBER = RGBColor(0xD9, 0x77, 0x06)
AMBER_BG = RGBColor(0xFE, 0xF3, 0xC7)
RED = RGBColor(0xDC, 0x26, 0x26)
RED_BG = RGBColor(0xFE, 0xE2, 0xE2)
BLUE_BG = RGBColor(0xDB, 0xEA, 0xFE)

FONT_NAME = "Segoe UI"


def set_bg(slide, color):
    fill = slide.background.fill
    fill.solid()
    fill.fore_color.rgb = color


def add_header(slide, title: str, subtitle: str, slide_num: int):
    set_bg(slide, BG_LIGHT)
    # Top navy bar
    bar = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, Inches(0), Inches(0), Inches(13.333), Inches(1.05))
    bar.fill.solid()
    bar.fill.fore_color.rgb = NAVY
    bar.line.fill.background()

    # Sky accent strip
    strip = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, Inches(0), Inches(1.05), Inches(13.333), Inches(0.05))
    strip.fill.solid()
    strip.fill.fore_color.rgb = SKY
    strip.line.fill.background()

    # Title
    tb = slide.shapes.add_textbox(Inches(0.55), Inches(0.14), Inches(11.6), Inches(0.5))
    tf = tb.text_frame
    tf.word_wrap = True
    tf.margin_left = tf.margin_top = tf.margin_right = tf.margin_bottom = 0
    p = tf.paragraphs[0]
    p.text = title
    p.font.name = FONT_NAME
    p.font.size = Pt(24)
    p.font.bold = True
    p.font.color.rgb = WHITE

    # Subtitle
    stb = slide.shapes.add_textbox(Inches(0.55), Inches(0.64), Inches(11.6), Inches(0.32))
    stf = stb.text_frame
    stf.word_wrap = True
    stf.margin_left = stf.margin_top = stf.margin_right = stf.margin_bottom = 0
    sp = stf.paragraphs[0]
    sp.text = subtitle
    sp.font.name = FONT_NAME
    sp.font.size = Pt(12.5)
    sp.font.color.rgb = RGBColor(0xCB, 0xD5, 0xE1)

    # Footer
    ft = slide.shapes.add_textbox(Inches(0.55), Inches(7.12), Inches(9.5), Inches(0.3))
    ftf = ft.text_frame
    fp = ftf.paragraphs[0]
    fp.text = "Android On-Device Face Recognition · OpenCV 4.14.0 + YuNet + SFace"
    fp.font.name = FONT_NAME
    fp.font.size = Pt(10)
    fp.font.color.rgb = SLATE_MUTED

    nt = slide.shapes.add_textbox(Inches(11.8), Inches(7.12), Inches(1.0), Inches(0.3))
    ntf = nt.text_frame
    np_ = ntf.paragraphs[0]
    np_.text = f"{slide_num} / 11"
    np_.alignment = PP_ALIGN.RIGHT
    np_.font.name = FONT_NAME
    np_.font.size = Pt(10)
    np_.font.bold = True
    np_.font.color.rgb = SLATE_MUTED


def add_card(slide, left, top, width, height, fill_color=WHITE, border_color=CARD_BORDER):
    shape = slide.shapes.add_shape(MSO_SHAPE.ROUNDED_RECTANGLE, left, top, width, height)
    shape.adjustments[0] = 0.04
    shape.fill.solid()
    shape.fill.fore_color.rgb = fill_color
    shape.line.color.rgb = border_color
    shape.line.width = Pt(1)
    return shape


def add_picture_fit(slide, img_path: Path, left, top, max_w, max_h):
    """Insert an image scaled uniformly to fit strictly inside (max_w x max_h) and centered."""
    pic = slide.shapes.add_picture(str(img_path), left, top)
    img_w, img_h = pic.width, pic.height
    scale = min(max_w / img_w, max_h / img_h)
    new_w = int(img_w * scale)
    new_h = int(img_h * scale)
    pic.width = new_w
    pic.height = new_h
    pic.left = int(left + (max_w - new_w) / 2)
    pic.top = int(top + (max_h - new_h) / 2)
    return pic


def add_bullets(slide, left, top, width, height, items, font_size=13, color=SLATE_TEXT, space_after=6):
    tb = slide.shapes.add_textbox(left, top, width, height)
    tf = tb.text_frame
    tf.word_wrap = True
    tf.margin_left = tf.margin_right = tf.margin_top = tf.margin_bottom = 0
    for idx, item in enumerate(items):
        p = tf.paragraphs[0] if idx == 0 else tf.add_paragraph()
        p.space_after = Pt(space_after)
        if isinstance(item, tuple):
            lead, body = item
            r1 = p.add_run()
            r1.text = f"• {lead}: "
            r1.font.name = FONT_NAME
            r1.font.size = Pt(font_size)
            r1.font.bold = True
            r1.font.color.rgb = NAVY
            r2 = p.add_run()
            r2.text = body
            r2.font.name = FONT_NAME
            r2.font.size = Pt(font_size)
            r2.font.color.rgb = color
        else:
            p.text = f"• {item}"
            p.font.name = FONT_NAME
            p.font.size = Pt(font_size)
            p.font.color.rgb = color
    return tb


def add_section_title(slide, left, top, width, text, color=NAVY, size=15):
    tb = slide.shapes.add_textbox(left, top, width, Inches(0.35))
    tf = tb.text_frame
    tf.word_wrap = True
    tf.margin_left = tf.margin_top = tf.margin_right = tf.margin_bottom = 0
    p = tf.paragraphs[0]
    p.text = text
    p.font.name = FONT_NAME
    p.font.size = Pt(size)
    p.font.bold = True
    p.font.color.rgb = color


def style_table(table, col_widths, headers, rows, font_size=10.5):
    for i, w in enumerate(col_widths):
        table.columns[i].width = w
    for c, h in enumerate(headers):
        cell = table.cell(0, c)
        cell.fill.solid()
        cell.fill.fore_color.rgb = NAVY
        cell.vertical_anchor = MSO_ANCHOR.MIDDLE
        p = cell.text_frame.paragraphs[0]
        p.text = h
        p.font.name = FONT_NAME
        p.font.size = Pt(font_size)
        p.font.bold = True
        p.font.color.rgb = WHITE
    for r_idx, row in enumerate(rows, start=1):
        bg = WHITE if r_idx % 2 == 1 else RGBColor(0xF1, 0xF5, 0xF9)
        for c_idx, val in enumerate(row):
            cell = table.cell(r_idx, c_idx)
            cell.fill.solid()
            cell.fill.fore_color.rgb = bg
            cell.vertical_anchor = MSO_ANCHOR.MIDDLE
            p = cell.text_frame.paragraphs[0]
            p.text = val
            p.font.name = FONT_NAME
            p.font.size = Pt(font_size)
            p.font.color.rgb = SLATE_DARK
            if c_idx == 0:
                p.font.bold = True


def build_presentation():
    prs = Presentation()
    prs.slide_width = Inches(13.333)
    prs.slide_height = Inches(7.5)
    blank = prs.slide_layouts[6]

    # ------------------------------------------------------------------
    # SLIDE 1: TITLE SLIDE
    # ------------------------------------------------------------------
    s1 = prs.slides.add_slide(blank)
    set_bg(s1, NAVY)

    accent = s1.shapes.add_shape(MSO_SHAPE.RECTANGLE, Inches(0.8), Inches(1.45), Inches(1.1), Inches(0.08))
    accent.fill.solid()
    accent.fill.fore_color.rgb = SKY
    accent.line.fill.background()

    tb = s1.shapes.add_textbox(Inches(0.8), Inches(1.75), Inches(11.6), Inches(1.8))
    tf = tb.text_frame
    tf.word_wrap = True
    p = tf.paragraphs[0]
    p.text = "Ứng dụng Android Nhận diện Khuôn mặt\nOn-Device qua Camera"
    p.font.name = FONT_NAME
    p.font.size = Pt(38)
    p.font.bold = True
    p.font.color.rgb = WHITE

    sub = s1.shapes.add_textbox(Inches(0.8), Inches(3.75), Inches(11.2), Inches(0.9))
    stf = sub.text_frame
    stf.word_wrap = True
    sp = stf.paragraphs[0]
    sp.text = "Phát hiện khuôn mặt YuNet + Trích xuất đặc trưng SFace chạy 100% cục bộ trên Android\nĐánh giá thực nghiệm C1–C10, hiệu chỉnh ngưỡng Cosine và tối ưu hiệu năng trên thiết bị thật"
    sp.font.name = FONT_NAME
    sp.font.size = Pt(16.5)
    sp.font.color.rgb = RGBColor(0xCB, 0xD5, 0xE1)

    pills = [
        "Kotlin + Compose",
        "CameraX + Room v2",
        "OpenCV 4.14.0",
        "ONNX Runtime 1.32",
        "YuNet · SFace · FAS",
    ]
    x = Inches(0.8)
    for text in pills:
        w = Inches(2.15)
        pill = s1.shapes.add_shape(MSO_SHAPE.ROUNDED_RECTANGLE, x, Inches(5.05), w, Inches(0.46))
        pill.adjustments[0] = 0.5
        pill.fill.solid()
        pill.fill.fore_color.rgb = SLATE_DARK
        pill.line.color.rgb = SKY
        pill.line.width = Pt(1)
        ptf = pill.text_frame
        ptf.vertical_anchor = MSO_ANCHOR.MIDDLE
        pp = ptf.paragraphs[0]
        pp.text = text
        pp.alignment = PP_ALIGN.CENTER
        pp.font.name = FONT_NAME
        pp.font.size = Pt(11.5)
        pp.font.bold = True
        pp.font.color.rgb = SKY
        x += w + Inches(0.18)

    meta = s1.shapes.add_textbox(Inches(0.8), Inches(6.2), Inches(11.6), Inches(0.7))
    mtf = meta.text_frame
    mp = mtf.paragraphs[0]
    mp.text = "Thiết bị kiểm thử: OPPO CPH2325 (MT6765G) · XVN (Android 15) · Pixel 7 AVD   |   30/12/2026"
    mp.font.name = FONT_NAME
    mp.font.size = Pt(12.5)
    mp.font.color.rgb = RGBColor(0x94, 0xA3, 0xB8)

    # ------------------------------------------------------------------
    # SLIDE 2: OBJECTIVES & 5 CRITERIA
    # ------------------------------------------------------------------
    s2 = prs.slides.add_slide(blank)
    add_header(s2, "1. Mục tiêu MVP & 5 Tiêu chí Cốt lõi", "Phạm vi xây dựng ứng dụng 100% on-device và 5 tiêu chí kiểm soát chất lượng", 2)

    add_card(s2, Inches(0.55), Inches(1.35), Inches(5.85), Inches(5.45))
    add_section_title(s2, Inches(0.8), Inches(1.55), Inches(5.3), "Phạm vi MVP đã hoàn thành", BLUE, 16)
    add_bullets(s2, Inches(0.8), Inches(2.0), Inches(5.3), Inches(4.5), [
        ("Camera thời gian thực", "CameraX PreviewView + ImageAnalysis 480×640 trên cả Emulator (Webcam0) và điện thoại Android thật."),
        ("AI 100% On-Device", "Tích hợp OpenCV 4.14.0 + YuNet (detect) + SFace (embedding 128-dim), không phụ thuộc server/cloud."),
        ("Đăng ký 5 góc & Room DB", "Hướng dẫn chụp 5 góc (Thẳng · Trái · Phải · Trên · Dưới), lưu đủ 5 vector L2 riêng biệt; xem/sửa tên/xóa trong app."),
        ("Nhận diện 1:N & Từ chối người lạ", "So khớp đa mẫu (max Cosine Similarity) với ngưỡng hiệu chỉnh T = 0.60, M = 0.05; trả \"Unknown\" cho người lạ."),
        ("Đánh giá & Bàn giao đầy đủ", "Harness ghi CSV trong app, báo cáo C1–C10, hồ sơ license, APK debug/release, demo & slide."),
    ], font_size=12.5, space_after=10)

    add_card(s2, Inches(6.65), Inches(1.35), Inches(6.13), Inches(5.45))
    add_section_title(s2, Inches(6.9), Inches(1.55), Inches(5.6), "Đáp ứng 5 Tiêu chí Bắt buộc", GREEN, 16)
    add_bullets(s2, Inches(6.9), Inches(2.0), Inches(5.6), Inches(4.5), [
        ("TC1 — License & Bằng chứng", "Kiểm chứng LICENSE gốc, URL, commit, SHA-256 (khớp 100%); THIRD_PARTY_NOTICES.md + LicenseDialog trong app."),
        ("TC2 — Smoke Test ONNX sớm", "PASS Gate G1 (ảnh tĩnh), G2 (YuNet live), G3 (SFace live) trên cả Pixel 7 AVD và OPPO CPH2325."),
        ("TC3 — Đánh giá định lượng", "Log 1.056 frame + đo hiệu năng bản release (latency p50/p95, FPS, CPU, RAM, pin, nhiệt độ 12 phút)."),
        ("TC4 — Similarity ≠ Xác suất", "Nhãn \"Tương đồng (cosine)\", KHÔNG hiển thị \"%\", có HUD Debug bật/tắt 1 chạm."),
        ("TC5 — Kịch bản thực tế C1–C10", "Đo đạc có kiểm soát (C1, C4, C5, C6, C7, C8, C9, C10) và ghi nhận trung thực hạn chế C2/C3."),
    ], font_size=12.5, space_after=10)

    # ------------------------------------------------------------------
    # SLIDE 3: ARCHITECTURE & PIPELINE
    # ------------------------------------------------------------------
    s3 = prs.slides.add_slide(blank)
    add_header(s3, "2. Kiến trúc Hệ thống & Pipeline On-Device", "Luồng xử lý khung hình thời gian thực và các tối ưu hiệu năng đã áp dụng", 3)

    steps = [
        ("1. CameraX", "ImageAnalysis\n480×640 YUV\nKEEP_ONLY_LATEST", BLUE),
        ("2. Preprocess", "FramePreprocessor\nYUV → BGR trực tiếp\nXoay & lật gương", SLATE_DARK),
        ("3. YuNet", "FaceDetectorYN\nCo tối đa 320px\nBBox + 5 landmarks", BLUE),
        ("4. SFace", "FaceRecognizerSF\nalignCrop ảnh gốc\n128-dim L2 norm", SLATE_DARK),
        ("5. Matcher", "Cosine 1:N\nT=0.60, M=0.05\nTên / Unknown", GREEN),
    ]
    sx = Inches(0.55)
    for i, (stitle, sdesc, scolor) in enumerate(steps):
        box = s3.shapes.add_shape(MSO_SHAPE.ROUNDED_RECTANGLE, sx, Inches(1.55), Inches(2.25), Inches(1.65))
        box.adjustments[0] = 0.08
        box.fill.solid()
        box.fill.fore_color.rgb = scolor
        box.line.fill.background()
        tf = box.text_frame
        tf.word_wrap = True
        tf.vertical_anchor = MSO_ANCHOR.MIDDLE
        p1 = tf.paragraphs[0]
        p1.text = stitle
        p1.alignment = PP_ALIGN.CENTER
        p1.font.name = FONT_NAME
        p1.font.size = Pt(14)
        p1.font.bold = True
        p1.font.color.rgb = WHITE
        p2 = tf.add_paragraph()
        p2.space_before = Pt(6)
        p2.text = sdesc
        p2.alignment = PP_ALIGN.CENTER
        p2.font.name = FONT_NAME
        p2.font.size = Pt(11)
        p2.font.color.rgb = RGBColor(0xE2, 0xE8, 0xF0)

        if i < len(steps) - 1:
            arr = s3.shapes.add_shape(MSO_SHAPE.RIGHT_ARROW, sx + Inches(2.28), Inches(2.22), Inches(0.24), Inches(0.3))
            arr.fill.solid()
            arr.fill.fore_color.rgb = SLATE_MUTED
            arr.line.fill.background()
        sx += Inches(2.55)

    # Lower 3 cards
    add_card(s3, Inches(0.55), Inches(3.55), Inches(3.95), Inches(3.25))
    add_section_title(s3, Inches(0.8), Inches(3.75), Inches(3.45), "Lưu trữ & Đăng ký (Room DB)", BLUE, 14.5)
    add_bullets(s3, Inches(0.8), Inches(4.18), Inches(3.45), Inches(2.4), [
        "Bảng Person(id, name, embedding BLOB, sample_count).",
        "Enroll 5 góc (Thẳng·Trái·Phải·Trên·Dưới) → lưu 5 vector L2 riêng.",
        "So khớp lấy max Cosine trên 5 góc (tương thích ngược 1 mẫu cũ).",
    ], font_size=12, space_after=8)

    add_card(s3, Inches(4.68), Inches(3.55), Inches(3.95), Inches(3.25))
    add_section_title(s3, Inches(4.93), Inches(3.75), Inches(3.45), "Tối ưu & Điều tiết nhiệt", AMBER, 14.5)
    add_bullets(s3, Inches(4.93), Inches(4.18), Inches(3.45), Inches(2.4), [
        "Resize YuNet 480×640 → 240×320, quy đổi ngược 5 landmarks cho SFace.",
        "Giãn nhịp SFace theo độ dịch chuyển IoU (< 0.4 mới trích xuất lại).",
        "ThermalGovernor giảm số luồng OpenCV (4→3→2) theo nhiệt độ pin.",
    ], font_size=12, space_after=8)

    add_card(s3, Inches(8.81), Inches(3.55), Inches(3.97), Inches(3.25))
    add_section_title(s3, Inches(9.06), Inches(3.75), Inches(3.45), "Giao diện & Đánh giá (Compose)", GREEN, 14.5)
    add_bullets(s3, Inches(9.06), Inches(4.18), Inches(3.45), Inches(2.4), [
        "FaceOverlay vẽ bbox & nhãn bám theo khung hình.",
        "RecognitionOverlayPanel hiển thị Cosine Similarity & Debug HUD.",
        "EvalLogger ghi CSV bất đồng bộ (BufferedWriter) & LicenseDialog.",
    ], font_size=12, space_after=8)

    # ------------------------------------------------------------------
    # SLIDE 4: LICENSE & COMPLIANCE
    # ------------------------------------------------------------------
    s4 = prs.slides.add_slide(blank)
    add_header(s4, "3. Hồ sơ License & Kiểm toán Pháp lý [TC1]", "Toàn bộ thành phần có bản LICENSE gốc, nguồn tải, mã băm SHA-256 và màn hình Attribution trong app", 4)

    tbl_shape = s4.shapes.add_table(5, 5, Inches(0.55), Inches(1.35), Inches(12.23), Inches(2.85))
    style_table(
        tbl_shape.table,
        [Inches(2.3), Inches(2.5), Inches(1.35), Inches(3.68), Inches(2.4)],
        ["Thành phần", "Phiên bản / File", "License", "Nguồn & SHA-256 (khớp 100%)", "Bằng chứng"],
        [
            ["OpenCV Android SDK", "4.14.0 (module :opencv)", "Apache-2.0", "opencv/opencv tag 4.14.0\ne8cfaf2e...1f1116a7", "docs/licenses/opencv-4.14.0/"],
            ["YuNet (Detection)", "face_detection_yunet_2023mar.onnx\n(232,589 bytes)", "MIT", "opencv_zoo (eb9f4f2d)\n8f2383e4...ed2552fa4", "docs/licenses/yunet/\n+ SHA256SUMS"],
            ["SFace (Embedding)", "face_recognition_sface_2021dec.onnx\n(38,696,353 bytes)", "Apache-2.0", "opencv_zoo (eb9f4f2d)\n0ba9fbfa...87c34e79", "docs/licenses/sface/\n+ SHA256SUMS"],
            ["AndroidX / CameraX /\nRoom / Compose / Kotlin", "CameraX 1.4.1, Room 2.7.0,\nKotlin 2.2.10", "Apache-2.0", "Google Maven / JetBrains\n(app/build.gradle.kts)", "THIRD_PARTY_NOTICES.md\n+ LicenseDialog.kt"],
        ],
        font_size=10.5,
    )

    add_card(s4, Inches(0.55), Inches(4.45), Inches(12.23), Inches(2.35), fill_color=AMBER_BG, border_color=AMBER)
    add_section_title(s4, Inches(0.8), Inches(4.62), Inches(11.7), "Lưu ý kiểm toán pháp lý & Provenance quan trọng", AMBER, 14.5)
    add_bullets(s4, Inches(0.8), Inches(5.02), Inches(11.7), Inches(1.65), [
        ("Provenance SFace", "Repo nghiên cứu gốc zhongyy/SFace không có file LICENSE riêng; dự án dựa trên tuyên bố Apache-2.0 của thư mục model trên OpenCV Zoo (đã lưu chứng từ & ghi chú rõ)."),
        ("Provenance YuNet", "Mã huấn luyện gốc từ ShiqiYu/libfacedetection.train (BSD-3-Clause); thư mục model trên OpenCV Zoo phát hành theo MIT License."),
        ("Không đánh đồng Model Card", "Số liệu LFW 0.9940 / WIDER Face của tác giả KHÔNG phải độ chính xác của ứng dụng này; kết quả chỉ báo cáo từ dữ liệu tự đo."),
        ("Attribution trong app", "Người dùng có thể xem trực tiếp toàn bộ bản quyền & SHA-256 qua nút \"License\" trên thanh điều khiển (LicenseDialog.kt)."),
    ], font_size=11.5, space_after=5)

    # ------------------------------------------------------------------
    # SLIDE 5: SCORING & UI RULES (TC4)
    # ------------------------------------------------------------------
    s5 = prs.slides.add_slide(blank)
    add_header(s5, "4. Cách tính điểm & Quy tắc Hiển thị [TC4]", "Cosine Similarity đo độ tương đồng hình học giữa 2 vector đặc trưng — KHÔNG phải xác suất (%)", 5)

    add_card(s5, Inches(0.55), Inches(1.35), Inches(6.0), Inches(5.45))
    add_section_title(s5, Inches(0.8), Inches(1.55), Inches(5.5), "Công thức & Quy tắc Quyết định (FaceMatcher.kt)", BLUE, 15.5)

    formula_box = add_card(s5, Inches(0.8), Inches(2.05), Inches(5.5), Inches(1.65), fill_color=BLUE_BG, border_color=BLUE)
    ftf = formula_box.text_frame
    ftf.word_wrap = True
    ftf.vertical_anchor = MSO_ANCHOR.MIDDLE
    fp1 = ftf.paragraphs[0]
    fp1.text = "1. Chuẩn hóa L2:   e = v / ||v||₂   (v ∈ ℝ¹²⁸)"
    fp1.font.name = FONT_NAME
    fp1.font.size = Pt(13)
    fp1.font.bold = True
    fp1.font.color.rgb = NAVY
    fp2 = ftf.add_paragraph()
    fp2.space_before = Pt(6)
    fp2.text = "2. Multi-template Cosine:   sᵢ = maxₖ(q · tᵢ,ₖ)  ∈  [-1, 1]"
    fp2.font.name = FONT_NAME
    fp2.font.size = Pt(13)
    fp2.font.bold = True
    fp2.font.color.rgb = NAVY
    fp3 = ftf.add_paragraph()
    fp3.space_before = Pt(6)
    fp3.text = "3. Khớp ⇔  top1 ≥ T (0.60)  VÀ  (top1 − top2) ≥ M (0.05)"
    fp3.font.name = FONT_NAME
    fp3.font.size = Pt(13)
    fp3.font.bold = True
    fp3.font.color.rgb = BLUE

    add_bullets(s5, Inches(0.8), Inches(3.95), Inches(5.5), Inches(2.6), [
        ("Tại sao cần Margin M = 0.05", "Tránh nhận nhầm khi 2 người trong danh bạ có điểm top1 và top2 quá sát nhau (áp dụng khi gallery ≥ 2 người)."),
        ("Thay thế ngưỡng mặc định", "Ngưỡng khởi đầu 0.363 của OpenCV gây FAR_e2e = 21.4% trên máy thật; hiệu chỉnh lên T = 0.60 giảm FAR_e2e còn 4.8%."),
        ("Unit Test kiểm chứng", "FaceMatcherTest.kt (8/8 test PASS) kiểm tra chuẩn hóa L2, multi-template max cosine, ngưỡng T và margin M."),
    ], font_size=12.5, space_after=9)

    add_card(s5, Inches(6.78), Inches(1.35), Inches(6.0), Inches(5.45))
    add_section_title(s5, Inches(7.03), Inches(1.55), Inches(5.5), "Tại sao Similarity ≠ Xác suất (%)?", RED, 15.5)
    add_bullets(s5, Inches(7.03), Inches(2.05), Inches(5.5), Inches(2.2), [
        ("Không hiệu chuẩn xác suất", "Cosine similarity s = 0.65 KHÔNG có nghĩa là \"chắc chắn 65%\"; miền giá trị là [-1, 1] và phân bố phụ thuộc thiết bị, ánh sáng, kích thước danh bạ."),
        ("Cấm hiển thị % trên UI", "Không nhân 100, không dùng ký hiệu \"%\", không ghi \"xác suất\" hay \"độ chính xác\" khi chưa làm calibration (Platt scaling / logistic)."),
    ], font_size=12.5, space_after=10)

    # Mock UI badge card
    ui_card = add_card(s5, Inches(7.03), Inches(4.45), Inches(5.5), Inches(2.05), fill_color=NAVY, border_color=SKY)
    utf = ui_card.text_frame
    utf.word_wrap = True
    utf.vertical_anchor = MSO_ANCHOR.MIDDLE
    up0 = utf.paragraphs[0]
    up0.text = "HIỂN THỊ THỰC TẾ TRONG APP (RecognitionOverlayPanel.kt)"
    up0.font.name = FONT_NAME
    up0.font.size = Pt(10.5)
    up0.font.bold = True
    up0.font.color.rgb = SKY
    up1 = utf.add_paragraph()
    up1.space_before = Pt(8)
    up1.text = "✓  Đúng chuẩn:   Tương đồng (cosine): 0.784 (ngưỡng 0.600)"
    up1.font.name = FONT_NAME
    up1.font.size = Pt(12.5)
    up1.font.bold = True
    up1.font.color.rgb = RGBColor(0x86, 0xEF, 0xAC)
    up2 = utf.add_paragraph()
    up2.space_before = Pt(6)
    up2.text = "✗  Tuyệt đối tránh:   Độ chính xác: 78.4%   /   Xác suất: 78%"
    up2.font.name = FONT_NAME
    up2.font.size = Pt(12)
    up2.font.color.rgb = RGBColor(0xFC, 0xA5, 0xA5)
    up3 = utf.add_paragraph()
    up3.space_before = Pt(6)
    up3.text = "Debug HUD (bật/tắt 1 chạm): top1 · top2 · margin · FPS · ms · °C"
    up3.font.name = FONT_NAME
    up3.font.size = Pt(11)
    up3.font.color.rgb = RGBColor(0xCB, 0xD5, 0xE1)

    # ------------------------------------------------------------------
    # SLIDE 6: ON-DEVICE GATES & DATASET
    # ------------------------------------------------------------------
    s6 = prs.slides.add_slide(blank)
    add_header(s6, "5. Kiểm chứng On-Device (G1–G3) & Phương pháp Đánh giá", "Inference chạy hoàn toàn trên Android (Emulator + OPPO CPH2325) kèm hệ thống log CSV tự động", 6)

    t6 = s6.shapes.add_table(4, 4, Inches(0.55), Inches(1.35), Inches(12.23), Inches(2.2))
    style_table(
        t6.table,
        [Inches(2.1), Inches(3.8), Inches(3.2), Inches(3.13)],
        ["Gate kiểm chứng", "Nội dung kiểm thử", "Pixel 7 AVD (Webcam0)", "OPPO CPH2325 (Android 13)"],
        [
            ["G1 (Ngày 2)", "Load ONNX từ assets, detect ảnh tĩnh 960×1280", "PASS · 1 face · 176–1473 ms", "PASS · 1 face · 670.11 ms"],
            ["G2 (Ngày 4)", "YuNet live trên CameraX 480×640 + vẽ BBox", "PASS · 19.4–217.9 ms", "PASS · 110–160 ms (480×640)"],
            ["G3 (Ngày 5)", "SFace alignCrop 5 landmarks + L2 embedding live", "PASS · embed ~30–60 ms", "PASS · embed ~181 ms (trước tối ưu)"],
        ],
        font_size=11,
    )

    add_card(s6, Inches(0.55), Inches(3.85), Inches(5.95), Inches(2.95))
    add_section_title(s6, Inches(0.8), Inches(4.02), Inches(5.45), "Cấu trúc Tập dữ liệu Thực nghiệm", BLUE, 14.5)
    add_bullets(s6, Inches(0.8), Inches(4.42), Inches(5.45), Inches(2.2), [
        ("eval_log_day10.csv", "1.056 frame (7 clip): 679 Genuine (664 detect), 313 Impostor (182 detect), 64 C7 không có mặt."),
        ("Hiệu năng trước/sau", "eval_log_day12_before.csv (281 frame / 100.6s) vs eval_log_day12_after.csv (325 frame / 55.0s) bản release."),
        ("Chạy bền C10", "c10_sys_stats_after_...csv — 13 mốc cách nhau 60 giây (0 → 12 phút) trên OPPO CPH2325."),
    ], font_size=12, space_after=8)

    add_card(s6, Inches(6.73), Inches(3.85), Inches(6.05), Inches(2.95))
    add_section_title(s6, Inches(6.98), Inches(4.02), Inches(5.55), "Quy trình đo & Đảm bảo Riêng tư", GREEN, 14.5)
    add_bullets(s6, Inches(6.98), Inches(4.42), Inches(5.55), Inches(2.2), [
        ("EvalLogger trong app", "Gắn clip_id, subject_gt, condition; ghi bất đồng bộ 15 cột CSV (bbox, ms, top1_s, top2_s, margin, decision)."),
        ("Tái lập hoàn toàn", "Toàn bộ bảng số liệu và biểu đồ được sinh tự động bằng scripts/eval_day11_roc.py & eval_day13_report.py."),
        ("Quyền riêng tư", "Thu thập nội bộ theo docs/eval/consent.md, không đưa ảnh/video lên mạng hay server ngoài."),
    ], font_size=12, space_after=8)

    # ------------------------------------------------------------------
    # SLIDE 7: THRESHOLD SWEEP & ROC / SIMILARITY CHARTS
    # ------------------------------------------------------------------
    s7 = prs.slides.add_slide(blank)
    add_header(s7, "6. Chọn ngưỡng T/M & Phân bố Cosine Similarity [TC3]", "Quét ngưỡng trên 1.056 frame (cố định M = 0.05) → chọn T = 0.60 cân bằng TAR và FAR", 7)

    roc_img = EVAL_DIR / "roc_curve.png"
    dist_img = EVAL_DIR / "similarity_dist.png"
    if roc_img.exists():
        add_card(s7, Inches(0.55), Inches(1.28), Inches(6.0), Inches(3.88))
        add_picture_fit(s7, roc_img, Inches(0.65), Inches(1.36), Inches(5.8), Inches(3.72))
    if dist_img.exists():
        add_card(s7, Inches(6.78), Inches(1.28), Inches(6.0), Inches(3.88))
        add_picture_fit(s7, dist_img, Inches(6.88), Inches(1.36), Inches(5.8), Inches(3.72))

    # Compact threshold table at bottom
    t7 = s7.shapes.add_table(4, 7, Inches(0.55), Inches(5.32), Inches(12.23), Inches(1.62))
    style_table(
        t7.table,
        [Inches(1.3), Inches(1.4), Inches(1.4), Inches(1.4), Inches(1.4), Inches(1.4), Inches(3.93)],
        ["Ngưỡng T", "TAR_e2e", "FRR_e2e", "FAR_e2e", "TRR_e2e", "TAR_det", "Nhận xét quyết định"],
        [
            ["0.363 (mặc định)", "95.4%", "4.6%", "21.4%", "78.6%", "97.6%", "FAR quá cao — dễ nhận nhầm người lạ"],
            ["0.600 (CHỌN)", "84.4%", "15.6%", "4.8%", "95.2%", "86.3%", "Cân bằng tốt nhất (EER ≈ 10.4% @ T=0.57, MisID 0%)"],
            ["0.650 (chặt)", "77.5%", "22.5%", "1.9%", "98.1%", "79.2%", "Bảo mật chặt hơn (FAR_det = 3.3%) nhưng tăng FRR"],
        ],
        font_size=10.5,
    )

    # ------------------------------------------------------------------
    # SLIDE 8: REAL-WORLD CONDITIONS C1-C10
    # ------------------------------------------------------------------
    s8 = prs.slides.add_slide(blank)
    add_header(s8, "7. Kết quả Kiểm thử Ma trận Điều kiện C1–C10 [TC5]", "Đánh giá tại ngưỡng chính thức T = 0.60, M = 0.05 kèm phân tích lỗi nổi bật", 8)

    t8 = s8.shapes.add_table(9, 5, Inches(0.55), Inches(1.32), Inches(12.23), Inches(5.55))
    style_table(
        t8.table,
        [Inches(0.95), Inches(2.25), Inches(1.65), Inches(3.38), Inches(4.0)],
        ["Mã", "Điều kiện", "Cỡ mẫu (n)", "Kết quả chính (T = 0.60)", "Phân tích lỗi / Ghi chú"],
        [
            ["C1", "Bình thường (50–80 cm)", "255 (58g / 197i)", "Gen TAR: 100.0% · Imp TRR: 93.9%", "82/197 imp NoFace do màn hình phụ; 12 imp vượt 0.60"],
            ["C2–C3", "Thiếu sáng / Nghiêng 30–45°", "Định tính (Day 11)", "App ổn định; giảm nhận diện khi >35–45°", "Hạn chế: chưa có log CSV lớn tách riêng cho C2, C3"],
            ["C4", "Khoảng cách gần / TB / xa", "391 gen (100/140/151)", "Gần: 100% · TB: 78.6% · Xa: 60.9%", "Cự ly xa mặt nhỏ → 15/151 NoFace, điểm dao động mạnh"],
            ["C5", "Nhiều mặt (gen + imp)", "258 (142g / 116i)", "Gen TAR: 96.5% · Imp TRR: 97.4%", "Vẽ đủ bbox từng mặt; nhận nhầm giảm còn 3/116 frame"],
            ["C6", "Phụ kiện (đeo kính)", "88 gen", "Detect: 100% · Gen TAR: 86.4% (76/88)", "Kính làm giảm nhẹ similarity ở góc nghiêng (12 frame <0.6)"],
            ["C7", "Không có khuôn mặt", "64 empty", "False Positive: 0.0% (0/64)", "Đạt tuyệt đối không bbox giả, latency p50 = 31.1 ms"],
            ["C8", "2 nguồn camera", "AVD + OPPO thật", "PASS G1, G2, G3 trên cả 2 thiết bị", "Emulator ~50 ms (CPU PC); OPPO thật chậm hơn do MT6765G"],
            ["C9–C10", "Trộn & Chạy bền 12 phút", "992 frame + 13 mốc", "TRR 95.2%, FAR 4.8% · 12p không crash", "Ổn định 5.89 FPS, RAM 236–285 MB, nhiệt 43.9–44.4°C"],
        ],
        font_size=10,
    )

    # ------------------------------------------------------------------
    # SLIDE 9: PERFORMANCE BEFORE/AFTER & C10 ENDURANCE
    # ------------------------------------------------------------------
    s9 = prs.slides.add_slide(blank)
    add_header(s9, "8. Hiệu năng Release & Chạy bền 12 phút (OPPO CPH2325)", "So sánh Trước vs Sau tối ưu (MT6765G, Android 13, RAM 3.7 GB) và đối chiếu giả thuyết ban đầu", 9)

    p_img = EVAL_DIR / "perf_before_after.png"
    e_img = EVAL_DIR / "c10_endurance.png"
    if p_img.exists():
        add_card(s9, Inches(0.55), Inches(1.28), Inches(6.0), Inches(3.6))
        add_picture_fit(s9, p_img, Inches(0.65), Inches(1.36), Inches(5.8), Inches(3.44))
    if e_img.exists():
        add_card(s9, Inches(6.78), Inches(1.28), Inches(6.0), Inches(3.6))
        add_picture_fit(s9, e_img, Inches(6.88), Inches(1.36), Inches(5.8), Inches(3.44))

    # Metric callout row
    metrics = [
        ("End-to-End FPS", "2.78 → 5.89 FPS", "+112% (×2.12)", GREEN_BG, GREEN),
        ("Total Latency (p50)", "324.0 → 67.4 ms", "Giảm 79.2%", BLUE_BG, BLUE),
        ("Tải CPU trung bình", "452–531% → 256–270%", "Giảm ~50%", GREEN_BG, GREEN),
        ("Chạy bền 12 phút C10", "43.9–44.4°C · Pin -1%", "RAM 236–285 MB", AMBER_BG, AMBER),
    ]
    mx = Inches(0.55)
    for title, val, sub_t, bg_c, fg_c in metrics:
        c = add_card(s9, mx, Inches(5.02), Inches(2.92), Inches(1.18), fill_color=bg_c, border_color=fg_c)
        ctf = c.text_frame
        ctf.word_wrap = True
        ctf.vertical_anchor = MSO_ANCHOR.MIDDLE
        p1 = ctf.paragraphs[0]
        p1.text = title
        p1.alignment = PP_ALIGN.CENTER
        p1.font.name = FONT_NAME
        p1.font.size = Pt(10.5)
        p1.font.bold = True
        p1.font.color.rgb = SLATE_DARK
        p2 = ctf.add_paragraph()
        p2.text = val
        p2.alignment = PP_ALIGN.CENTER
        p2.font.name = FONT_NAME
        p2.font.size = Pt(13.5)
        p2.font.bold = True
        p2.font.color.rgb = fg_c
        p3 = ctf.add_paragraph()
        p3.text = sub_t
        p3.alignment = PP_ALIGN.CENTER
        p3.font.name = FONT_NAME
        p3.font.size = Pt(10)
        p3.font.color.rgb = SLATE_TEXT
        mx += Inches(3.10)

    note = s9.shapes.add_textbox(Inches(0.55), Inches(6.35), Inches(12.23), Inches(0.65))
    ntf = note.text_frame
    ntf.word_wrap = True
    np = ntf.paragraphs[0]
    np.text = "Đối chiếu trung thực giả thuyết ban đầu: Giả thuyết ≥10 FPS CHƯA ĐẠT (thực đo 5.89 FPS) do chip MT6765G chỉ có 8 nhân Cortex-A53 chạy OpenCV DNN FP32 trên CPU thuần (mỗi lần SFace chạy lại ~235 ms). Giả thuyết TRR ≥90% ĐẠT (95.2%), C7 FP≈0% ĐẠT (0.0%), Top-1 ≥85% ĐẠT trên frame detect (86.3%)."
    np.font.name = FONT_NAME
    np.font.size = Pt(10.5)
    np.font.color.rgb = SLATE_TEXT

    # ------------------------------------------------------------------
    # SLIDE 10: POST-DAY 15 UPGRADES & R8 / XVN VERIFICATION
    # ------------------------------------------------------------------
    s10_up = prs.slides.add_slide(blank)
    add_header(s10_up, "9. Nâng cấp Mở rộng & Kiến trúc Hoàn thiện", "Các cải tiến kỹ thuật bổ sung sau mốc Ngày 15 (tất cả chạy 100% on-device)", 10)

    add_card(s10_up, Inches(0.55), Inches(1.32), Inches(6.05), Inches(5.55), fill_color=WHITE, border_color=BLUE)
    add_section_title(s10_up, Inches(0.8), Inches(1.52), Inches(5.55), "AI, An toàn & Trải nghiệm Ứng dụng", BLUE, 15.5)
    add_bullets(s10_up, Inches(0.8), Inches(1.98), Inches(5.55), Inches(4.7), [
        ("Chống giả mạo Thụ động + Chủ động", "MiniFASNetV2+V1SE (2.7× & 4.0×, cache 2–3 frame) + tùy chọn Active Liveness (quay trái/phải/ngẩng lên qua 5 landmarks YuNet)."),
        ("Đăng ký 5 góc + Cập nhật +Mẫu + Backup JSON", "Lọc mờ/sáng/yaw/pitch, tự cắt ảnh đại diện 96×96, nút +Mẫu gộp thêm vector cho hồ sơ cũ và Sao lưu/Khôi phục JSON ngoại tuyến."),
        ("Đa mặt (1–3 người) + Xoay ngang ổn định", "Gắn nhãn tên + cosine dưới từng khung mặt; OrientationEventListener dựng thẳng mặt khi quay ngang + quy đổi ngược bbox."),
        ("Cài đặt toàn diện & Lịch sử No face → > T", "Chỉnh T/M, khoảng cách, 320/416px, SFace INT8, âm thanh/rung ngay trên UI; tìm kiếm/lọc & xuất attendance_history.csv."),
        ("Đa nguồn & Thiết bị 0 camera (XVN)", "CameraX (trước/sau), Chọn Video, Mẫu từ ảnh, Cam PC (adb reverse 127.0.0.1:8080), đo nhiệt SoC sysfs & log terminal."),
    ], font_size=11.1, space_after=7)

    add_card(s10_up, Inches(6.83), Inches(1.32), Inches(5.95), Inches(5.55), fill_color=BLUE_BG, border_color=SKY)
    add_section_title(s10_up, Inches(7.08), Inches(1.52), Inches(5.45), "Số đo Thực tế sau Nâng cấp (INT8, R8 & XVN)", NAVY, 15.5)
    add_bullets(s10_up, Inches(7.08), Inches(1.98), Inches(5.45), Inches(4.7), [
        ("Kiến trúc FaceRecognitionPipeline hợp nhất", "Gộp pipeline dùng chung cho Camera / Video / Cam PC (~500 dòng trùng lặp được loại bỏ), khóa synchronized an toàn tài nguyên native."),
        ("SFace FP32 vs INT8 + ONNX Runtime 1.32.0", "Bản SFace INT8 (OpenCV Zoo) chỉ 9.90 MB (nhẹ hơn 3.9× so với FP32 38.70 MB, cosine 0.9534 vs FP32); chuyển trực tiếp trong Cài đặt."),
        ("Tối ưu R8 / ProGuard + ARM ABI (Release)", "Dung lượng app-release.apk giảm từ 335.37 MB → 146.62 MB (-56.3%, đã gồm đủ 5 file ONNX kể cả INT8); debug giữ x86_64 cho AVD."),
        ("Xác minh Release trên XVN (Android 15)", "Chạy ổn định 0 crash dưới R8: OpenCV + ORT-XNNPACK + MiniFASNetV2+V1SE + Room DB v2; nhiệt 57.4°C (SoC COOL), RAM 172.8 MB."),
        ("Chất lượng kiểm thử tự động", "24/24 unit tests PASS (FaceMatcher, QualityGate, TemporalSmoother, Orientation, ActiveLiveness, BackupMerge, SmartEnroll, FAS)."),
    ], font_size=11.1, space_after=7)

    # ------------------------------------------------------------------
    # SLIDE 11: LIMITATIONS, ROADMAP & DEMO
    # ------------------------------------------------------------------
    s10 = prs.slides.add_slide(blank)
    add_header(s10, "10. Hạn chế, Hướng phát triển & Kịch bản Demo", "Ghi nhận trung thực giới hạn hiện tại và nội dung trình diễn thực tế", 11)

    add_card(s10, Inches(0.55), Inches(1.35), Inches(6.05), Inches(5.45), fill_color=RED_BG, border_color=RED)
    add_section_title(s10, Inches(0.8), Inches(1.55), Inches(5.55), "Hạn chế chính (Báo cáo trung thực)", RED, 15.5)
    add_bullets(s10, Inches(0.8), Inches(2.0), Inches(5.55), Inches(4.5), [
        ("Cỡ mẫu nhỏ (solo)", "Tập log chuẩn Day 10–13 gồm 2 ID trong Room DB; cần mở rộng ≥5–10 người thật và tách độc lập Calibration / Test."),
        ("Thiếu log CSV lớn cho C2 / C3", "Ánh sáng yếu và góc nghiêng sâu mới kiểm tra định tính, chưa thu đủ số frame riêng biệt."),
        ("Giới hạn Passive Liveness (1 camera RGB)", "MiniFASNetV2+V1SE chặn tốt ảnh in/màn hình cơ bản trên máy thật, nhưng chưa chống mặt nạ 3D, màn hình siêu nét hoặc domain shift trên webcam laptop."),
        ("Similarity chưa Calibration", "Điểm cosine nằm trong [-1, 1], không mang ý nghĩa xác suất % (tuân thủ nghiêm TC4)."),
        ("Giới hạn phần cứng MT6765G", "GPU PowerVR GE8320 không tăng tốc được SFace qua NNAPI (chậm hơn CPU 16×) nên mặc định giữ ORT-XNNPACK CPU."),
    ], font_size=11.5, space_after=8)

    add_card(s10, Inches(6.83), Inches(1.35), Inches(5.95), Inches(2.65), fill_color=WHITE, border_color=BLUE)
    add_section_title(s10, Inches(7.08), Inches(1.53), Inches(5.45), "Hướng phát triển tiếp theo", BLUE, 15)
    add_bullets(s10, Inches(7.08), Inches(1.95), Inches(5.45), Inches(1.9), [
        ("Lượng tử hóa INT8 / NPU", "Chuyển SFace sang INT8 QDQ để tận dụng NPU trên các SoC đời mới, đẩy tốc độ lên ≥15–20 FPS."),
        ("Đánh giá chuẩn hóa", "Thu thập thêm dữ liệu ≥10 người thật, tách tập Calibration & Test, bổ sung CSV riêng cho C2, C3 và bài test spoof chuẩn."),
        ("Liveness kết hợp chủ động", "Bổ sung kiểm tra chớp mắt / quay đầu theo yêu cầu ngẫu nhiên (Active Liveness) kết hợp MiniFASNet."),
    ], font_size=11.3, space_after=6)

    add_card(s10, Inches(6.83), Inches(4.2), Inches(5.95), Inches(2.6), fill_color=NAVY, border_color=SKY)
    add_section_title(s10, Inches(7.08), Inches(4.38), Inches(5.45), "Nội dung Video Demo (OPPO · AVD · XVN)", SKY, 15)
    add_bullets(s10, Inches(7.08), Inches(4.8), Inches(5.45), Inches(1.85), [
        "1. Phát hiện & nhận diện đa mặt (nhãn tên + cosine, không %).",
        "2. Đăng ký 5 góc tự động → xem Danh bạ có ảnh đại diện 96×96.",
        "3. Mở Cài đặt (T/M/khoảng cách), Lịch sử điểm danh & xuất CSV.",
        "4. Kiểm tra người lạ (Unknown), Anti-Spoofing & màn hình License.",
    ], font_size=11.3, color=RGBColor(0xE2, 0xE8, 0xF0), space_after=6)

    OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    prs.save(str(OUT_PATH))
    print(f"Saved presentation to {OUT_PATH} ({OUT_PATH.stat().st_size:,} bytes)")


if __name__ == "__main__":
    build_presentation()
