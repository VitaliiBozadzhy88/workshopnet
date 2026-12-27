# WorkshopNet station apps — Aligner design and vehicle photos (v2.7.2)

## What the station apps provide

All six Generic Workshop-Net station apps share one screen layout, taken from WorkshopNet Aligner:

| Area | Look and function |
|---|---|
| Title bar | Navy gradient. Shows **WorkshopNet**, the product name in italics, the vehicle (plate · model · year · colour), the NETMAN status, the technician and the clock |
| Instruction strip | Lilac strip with the next step for the technician |
| Left sidebar | Silver text cards of equal height (46 px). The active page has a yellow frame |
| Centre | Light panels with chrome headers |
| Bottom bar | Chrome buttons and a green main action button, all 56 px high |
| Buttons in panels | One height (40 px) for every button in a panel |
| Vehicle panel | Cut-out photo of the real vehicle (make + model) on a uniform studio backdrop. Status points are shown with call-out labels |

The six apps:

- Generic Workshop-Net ATF Unit
- Generic Workshop-Net Dyno
- Generic Workshop-Net Noise Meter
- Generic Workshop-Net TPMS
- Generic Workshop-Net Coating Gauge
- Generic Workshop-Net Visual Inspection

## Vehicle panel

- **Four views:** front left, rear left, rear right and front right. Drag sideways to walk around the car, or use the view buttons.
- **View choice:** the panel opens the view that shows the most important points (red points first).
- **Points on the far side** are counted in the bar above the photo (*n point(s) on the other side*).
- **Correcting a point:** Shift + drag moves it. The position is saved for this photo and view.
- **Credits:** the photo credit (author, licence, Wikimedia Commons) is shown under the photo.

| App | Points on the vehicle |
|---|---|
| TPMS | Valve of every wheel: pressure, battery, *no response* (green / amber / red / grey) |
| Coating Gauge | Every measured panel with its max. thickness and verdict colour. The next panel is yellow. Click a point to measure that panel |
| Visual Inspection | Every amber / red finding and the selected item. Existing damage pins are violet. The lift is shown when the vehicle is raised |
| Noise Meter | Exhaust outlet(s) with the live LAF and the result against the limit. The microphone is drawn at 0.5 m / 45° |
| Dyno | Vehicle on the roller set (rollers turn while the vehicle runs). Driven axle in orange with wheel power and speed |
| ATF Unit | Vehicle on the lift. Transmission point with step and ATF temperature, plus *IN* / *OUT* connection points with volumes |

The vehicle photo is the only vehicle image in the apps: it is also used for the damage walk-around (click the body to add a pin, click a pin to remove it), the side bar of Visual Inspection (lift position and urgent findings), the dyno set-up and the noise set-up. The TPMS tool screen lists the four wheels with pressure and status.

If no photo of a vehicle exists yet, the panel shows the vehicle name, the command that adds the photos, and all status points as a list.

## Vehicle photos of the demo fleet

31 models are covered, each with a front and a rear photo from Wikimedia Commons (CC / public domain). The photo of the other side is a mirror image. The wheels are marked on every photo.

| Folder | Vehicles |
|---|---|
| audi_a4_avant_b9, audi_q5_fy | Audi A4 Avant, Q5 |
| bmw_e65, bmw_g21, bmw_x3_g01 | BMW 745i (E65), 320d Touring, X3 |
| ford_focus_mk4_turnier, ford_galaxy_mk2 (until 2014), ford_galaxy_mk3 (from 2015), ford_transit_custom | Ford |
| hyundai_tucson_nx4 | Hyundai Tucson |
| mb_w168, mb_w177, mb_w213, mb_s205 (C T-Modell until 2020), mb_s206 (from 2021), mb_sprinter_907 | Mercedes-Benz |
| opel_astra_g, opel_corsa_f | Opel |
| renault_kangoo_3, renault_megane_scenic_1 | Renault |
| seat_leon_4_st | SEAT León Sportstourer (photo: CUPRA León Sportstourer, same body) |
| skoda_enyaq, skoda_octavia_4_combi | Škoda |
| tesla_model3 | Tesla Model 3 |
| toyota_rav4_xa50 | Toyota RAV4 |
| vw_golf_4, vw_golf_8, vw_id4, vw_passat_b8_variant, vw_polo_6, vw_tiguan_2 | Volkswagen |

Only a front photo: Opel Corsa F, Mercedes-Benz Sprinter (camper version on the photo).

## Adding the vehicle photos (once per workstation)

`tools/carphotos/prepare_car_photos.py` runs these steps:

1. Reads the Wikimedia Commons categories of the demo fleet (31 models, `car_photos_manifest.json`).
2. Keeps freely licensed photos only (CC / public domain).
3. Removes the background (rembg / U2-Net).
4. Detects whether the photo shows the front or the rear of the vehicle, and which side. For your own photos, set them with `--hint front|rear` and `--side L|R`.
5. Finds the wheels from the dark tyre pixels on the bottom edge of the vehicle.
6. Writes `photos/<model>/front_l.png … rear_r.png`, `views.properties` and `credits.txt`. The missing side of each view is created by mirroring the photo.
7. Writes `photos/_review.jpg`, a contact sheet of all vehicles for a quick check.

Wikimedia requires a contact (e-mail or web site) in every automated request. Pass yours with `--contact`. Run the script on the workstation itself: Wikimedia limits requests from shared cloud servers.

```bash
cd ~/Desktop/WorkshopNetManager
python3 -m pip install --user "rembg[cpu]" opencv-python-headless pillow numpy
python3 tools/carphotos/prepare_car_photos.py --contact you@example.com
open photos/_review.jpg
```

Own photo of a vehicle (no download):

```bash
python3 tools/carphotos/prepare_car_photos.py --local front.jpg --hint front --side L --key vw_golf_4
python3 tools/carphotos/prepare_car_photos.py --local rear.jpg --hint rear --side L --key vw_golf_4
```

The apps look for photos in `./photos` and in `~/WorkshopNet/photos`.
