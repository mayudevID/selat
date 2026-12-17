#!/usr/bin/env python3
"""Static UI contract checks; runtime visual acceptance remains on-device."""
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "app/src/main/res"
ANDROID = "{http://schemas.android.com/apk/res/android}"
FILES = [
    "app/src/main/res/color/selat_action_text.xml",
    "app/src/main/res/color/selat_danger_action_text.xml",
    "app/src/main/res/drawable/daihatsu_only_logo.xml",
    "app/src/main/res/drawable/mitsubishi_only_logo.xml",
    "app/src/main/res/drawable/ic_catalog_placeholder.xml",
    "app/src/main/res/drawable/selat_action_danger.xml",
    "app/src/main/res/drawable/selat_action_primary.xml",
    "app/src/main/res/drawable/selat_action_secondary.xml",
    "app/src/main/res/drawable/selat_back.xml",
    "app/src/main/res/drawable/selat_card.xml",
    "app/src/main/res/drawable/selat_chevron.xml",
    "app/src/main/res/drawable/selat_chevron_down.xml",
    "app/src/main/res/drawable/selat_dark_panel.xml",
    "app/src/main/res/drawable/selat_error.xml",
    "app/src/main/res/drawable/selat_field.xml",
    "app/src/main/res/drawable/selat_notice.xml",
    "app/src/main/res/drawable/selat_photo_bg.xml",
    "app/src/main/res/drawable/selat_spinner_field.xml",
    "app/src/main/res/layout/activity_booking.xml",
    "app/src/main/res/layout/activity_change_password.xml",
    "app/src/main/res/layout/activity_detail_car.xml",
    "app/src/main/res/layout/activity_detail_profile.xml",
    "app/src/main/res/layout/activity_edit_address.xml",
    "app/src/main/res/layout/activity_edit_profile.xml",
    "app/src/main/res/layout/activity_home.xml",
    "app/src/main/res/layout/activity_location_car.xml",
    "app/src/main/res/layout/activity_login.xml",
    "app/src/main/res/layout/activity_pick_car.xml",
    "app/src/main/res/layout/activity_profile.xml",
    "app/src/main/res/layout/activity_register.xml",
    "app/src/main/res/layout/activity_reset_password.xml",
    "app/src/main/res/layout/activity_sandbox_payment.xml",
    "app/src/main/res/layout/activity_search_car.xml",
    "app/src/main/res/layout/activity_supabase_account.xml",
    "app/src/main/res/layout/activity_transaction.xml",
    "app/src/main/res/layout/item_booking_record.xml",
    "app/src/main/res/layout/item_catalog_featured.xml",
    "app/src/main/res/layout/item_catalog_result.xml",
    "app/src/main/res/layout/item_sandbox_payment_attempt.xml",
    "app/src/main/res/values-night/themes.xml",
    "app/src/main/res/values/selat_design.xml",
    "app/src/main/res/values/themes.xml",
    "app/src/main/res/xml/activity_detail_car_scene.xml",
    "core/src/main/res/layout/list_car_brand.xml",
    "core/src/main/res/layout/list_car_brands_to_pick_cardview.xml",
]


def nodes(file, root=None):
    # Reuse the parsed tree when checking parent/child object identity.
    if root is None:
        root = ET.parse(file).getroot()
    result = {}
    for node in root.iter():
        ident = node.get(ANDROID + "id", "")
        if not ident.startswith(("@+id/", "@id/")):
            continue
        ident = ident.split("/", 1)[1]
        assert ident not in result, f"Duplicate ID {ident}: {file.name}"
        result[ident] = node
    return result


for name in FILES:
    if '/layout/' in name:
        nodes(ROOT / name)
    else:
        ET.parse(ROOT / name)

# Check the interaction-critical types and presentation hierarchy. This does
# not substitute for ViewBinding compilation, resource linking or device UAT.
contracts = {
    "activity_booking": {
        "booking_location": "Spinner", "booking_pickup": "SelatActionField",
        "booking_return": "SelatActionField", "booking_quote": "SelatActionSecondary",
        "booking_submit": "SelatAction", "booking_payment": "SelatAction",
        "booking_cancel": "SelatActionDanger", "booking_refresh": "SelatActionSecondary",
        "booking_status": "TextView", "booking_quote_total": "TextView",
        "booking_receipt_total": "TextView",
    },
    "activity_sandbox_payment": {
        "payment_total": "TextView", "payment_status": "TextView",
        "payment_prepare": "SelatAction", "payment_open_checkout": "SelatAction",
        "payment_refresh": "SelatActionSecondary", "payment_verify_attempt": "SelatActionSecondary",
        "payment_attempt_list": "LinearLayout",
    },
    "item_sandbox_payment_attempt": {
        "attempt_reference": "TextView", "attempt_status": "TextView",
        "attempt_amount": "TextView", "attempt_details": "TextView", "attempt_review": "TextView",
    },
    "activity_login": {"email_edit_text": "EditText", "pass_edit_text": "EditText",
                       "login_button": "TextView", "auth_social_group": "LinearLayout"},
    "activity_register": {"name_edit_text": "EditText", "email_edit_text": "EditText",
                          "pass_edit_text": "EditText", "confirm_pass_edit_text": "EditText",
                          "register_button": "TextView", "auth_social_group": "LinearLayout"},
    "activity_profile": {"circle_image_view": "CircleImageView", "edit_photo_button": "ImageView",
                         "data_pribadi_row": "LinearLayout", "transaksi_row": "LinearLayout",
                         "pembayaran_row": "LinearLayout", "keluar_row": "LinearLayout"},
    "item_booking_record": {"booking_row_status": "TextView", "booking_row_price": "TextView"},
}
for layout in ("item_catalog_featured", "item_catalog_result"):
    contracts[layout] = {"catalog_card_image": "ImageView", "catalog_card_name": "TextView",
                         "catalog_card_meta": "TextView", "catalog_card_price": "TextView"}

count = 0
for layout, required in contracts.items():
    views = nodes(RES / "layout" / f"{layout}.xml")
    for ident, expected in required.items():
        assert ident in views, f"Missing {layout}/{ident}"
        view = views[ident]
        if expected.startswith("SelatAction"):
            assert view.tag.endswith("AppCompatButton"), f"Not a button: {ident}"
            assert view.get("style") == "@style/" + expected, f"Wrong CTA style: {ident}"
        else:
            assert view.tag.rsplit(".", 1)[-1] == expected, f"Wrong view type: {ident}"
        count += 1

# The rental CTA must not be affected by a MotionScene or scroll out of
# view. Check the actual parent and constraints, not only its presence.
APP = "{http://schemas.android.com/apk/res-auto}"
detail = ET.parse(RES / "layout/activity_detail_car.xml").getroot()
direct = {child.get(ANDROID + "id"): child for child in detail}
cta = direct["@+id/pay_button"]
scroll = direct["@+id/detail_scroll"]
assert cta.tag.endswith("CardView")
assert cta.get(ANDROID + "visibility") == "gone"
assert cta.get(APP + "layout_constraintBottom_toBottomOf") == "parent"
assert scroll.get(ANDROID + "layout_height") == "0dp"
assert scroll.get(APP + "layout_constraintBottom_toTopOf") == "@id/pay_button"
assert scroll.find(".//*[@"+ANDROID+"id='@+id/pay_button']") is None
scene = ET.parse(RES / "xml/activity_detail_car_scene.xml").getroot()
assert all(node.get(ANDROID + "id") not in ("@id/pay_button", "@+id/pay_button") for node in scene.iter())
label = nodes(RES / "layout/activity_detail_car.xml")["pay_button_label"]
assert label.get(ANDROID + "minHeight") == "56dp"
print("PASS fixed rental CTA outside scroll and MotionScene")

# Description text aligns with the heading when the legacy location icon is
# GONE: icon spacing belongs to the icon, never to the text.
detail_views = nodes(RES / "layout/activity_detail_car.xml")
description_row = detail_views["detail_description_row"]
description_icon = detail_views["icon_4"]
description_text = detail_views["desc_4"]
assert description_row.tag == "LinearLayout"
assert description_row.get(ANDROID + "orientation") == "horizontal"
assert description_row.get(ANDROID + "layout_marginHorizontal") == detail_views["location"].get(ANDROID + "layout_marginStart")
assert list(description_row) == [description_icon, description_text]
assert description_icon.get(ANDROID + "layout_marginEnd") == "15dp"
assert description_text.get(ANDROID + "layout_marginStart") is None
assert description_text.get(ANDROID + "layout_weight") == "1"
assert detail_views["maps_display"].get(APP + "layout_constraintTop_toBottomOf") == "@id/detail_description_row"
activity = (ROOT / "app/src/main/java/com/ppm/selat/detail_car/DetailCarActivity.kt").read_text()
assert "binding.icon4.visibility = View.GONE" in activity
print("PASS description alignment without hidden legacy icon spacing")

# Seeded manufacturers must have local drawable symbols. Each new vector has
# only the source mark path, no opaque rectangular canvas, tint or background.
adapter = (ROOT / "app/src/main/java/com/ppm/selat/pick_car/CatalogManufacturerPickAdapter.kt").read_text()
seed = (ROOT / "supabase/seed.sql").read_text()
for slug, fill in (("daihatsu", "#d32126"), ("mitsubishi", "#e60012")):
    assert f"'{slug}',true" in seed
    assert f'"{slug}" -> R.drawable.{slug}_only_logo' in adapter
    logo = ET.parse(RES / "drawable" / f"{slug}_only_logo.xml").getroot()
    assert logo.tag == "vector"
    assert logo.get(ANDROID + "tint") is None
    assert logo.get(ANDROID + "background") is None
    assert len(logo) == 1 and logo[0].tag == "group"
    assert len(logo[0]) == 1 and logo[0][0].tag == "path"
    assert logo[0][0].get(ANDROID + "fillColor") == fill
    assert logo[0][0].get(ANDROID + "pathData")
assert 'else -> R.drawable.all_brands_pick' in adapter
print("PASS seeded Daihatsu and Mitsubishi transparent local brand symbols")

# Catalog rendering uses standard AndroidX scrolling widgets and one
# scrolling result host; loading/empty states cannot move the header.
home_layout = ET.parse(RES / "layout/activity_home.xml").getroot()
pick_layout = ET.parse(RES / "layout/activity_pick_car.xml").getroot()
for root in (home_layout, pick_layout):
    assert all("com.factor.bouncy" not in node.tag for node in root.iter())
home_views = nodes(RES / "layout/activity_home.xml", root=home_layout)
for ident in ("rv_list_car_brands", "rv_list_sedan", "rv_list_suv"):
    assert home_views[ident].tag == "androidx.recyclerview.widget.RecyclerView"
pick_views = nodes(RES / "layout/activity_pick_car.xml", root=pick_layout)
assert pick_views["rv_list_manufacturer_car_to_pick"].tag == "androidx.recyclerview.widget.RecyclerView"
assert pick_views["rv_list_manufacturer_car_to_pick"].get(ANDROID + "nestedScrollingEnabled") == "false"
result_host = pick_views["catalog_results"]
assert result_host in list(pick_layout)
assert result_host.get(APP + "layout_behavior") == "@string/appbar_scrolling_view_behavior"
assert list(result_host) == [pick_views[name] for name in ("nsv_data_load", "nsv_data_loading", "nsv_data_missing")]
assert all(node.get(APP + "layout_anchor") is None for node in pick_layout.iter())
assert pick_views["rv_list_available_car_to_pick"].get(ANDROID + "layout_height") == "match_parent"
assert "notifyDataSetChanged()" not in adapter
print("PASS stable catalog scroll containers and targeted manufacturer updates")

# WCAG contrast of the authored foreground/background design tokens.
colors = {el.get("name"): el.text for el in ET.parse(RES / "values/selat_design.xml").getroot()
          if el.tag == "color"}


def luminance(color):
    rgb = [int(color[index:index + 2], 16) / 255 for index in (1, 3, 5)]
    linear = [v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4 for v in rgb]
    return sum(value * weight for value, weight in zip(linear, (0.2126, 0.7152, 0.0722)))


pairs = [
    ("selat_ink", "selat_brand"), ("selat_ink", "selat_surface"),
    ("selat_muted", "selat_surface"), ("selat_muted", "selat_canvas"),
    ("selat_brand_ink", "selat_brand_soft"), ("selat_success_ink", "selat_success_bg"),
    ("selat_danger_ink", "selat_danger_bg"),
]
for fg, bg in pairs:
    lo, hi = sorted((luminance(colors[fg]), luminance(colors[bg])))
    ratio = (hi + 0.05) / (lo + 0.05)
    assert ratio >= 4.5, f"Insufficient text contrast {fg}/{bg}: {ratio:.2f}"

print(f"PASS Selat UI contract: {len(FILES)} XML resources, {count} view contracts, {len(pairs)} text contrast pairs")
