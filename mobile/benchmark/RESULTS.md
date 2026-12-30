# ORB, SIFT and DINOv2 Small on the phone

Run on 27 December 2026 on an OPPO A72 (CPH2067, Android 11), to choose the recognition method of the mobile
app. It is not the final evaluation of the whole system.

## Setup

- **Photos:** 54, in two groups.
  - `tuning`, 20 photos (19 of artworks in the catalogue): used to choose the acceptance rules.
  - `new`, 34 photos (14 of artworks in the catalogue, 20 of other places): **never used to choose the rules**.
- **Catalogue:** 20 artworks in Rome, with 2 Wikimedia Commons images each.
- **Same conditions:** same phone, photos and reference images; one method at a time; each photo once.
- **Acceptance rules, fixed before looking at the results of the new photos:**
  - ORB and SIFT: ratio test 0.8, geometric check with MAGSAC (a RANSAC variant), at least 15 inliers and
    1.5 times the inliers of the second artwork;
  - DINOv2 Small (8-bit weights, 224 px, ONNX Runtime with 4 threads): cosine similarity of at least 0.65 and at
    least 0.10 more than the second artwork.

"Accepted" means that the phone shows the result by itself. The other photos go to the edge: they are not errors.

## Recognition

### New photos (the result that matters)

| Method | Right artwork ranked first | Accepted and right | Accepted but wrong | Not in the catalogue but accepted |
|---|---|---|---|---|
| ORB, 500 points (`orb-v1`) | 3 of 14 | 1 of 14 | 0 | 0 of 20 |
| ORB, 1500 points | 8 of 14 | 3 of 14 | 0 | 0 of 20 |
| SIFT, 1500 points | 5 of 14 | 4 of 14 | 0 | 0 of 20 |
| **DINOv2 Small** | **13 of 14** | **9 of 14** | **0** | **0 of 20** |

### Photos used to choose the rules (optimistic)

| Method | Right artwork ranked first | Accepted and right | Accepted but wrong | Not in the catalogue but accepted |
|---|---|---|---|---|
| ORB, 500 points (`orb-v1`) | 6 of 19 | 0 of 19 | 0 | 0 of 1 |
| ORB, 1500 points | 5 of 19 | 0 of 19 | 0 | 0 of 1 |
| SIFT, 1500 points | 8 of 19 | 2 of 19 | 0 | 0 of 1 |
| **DINOv2 Small** | **16 of 19** | **13 of 19** | **0** | 0 of 1 |

## Time on the phone

Median in milliseconds on all 54 photos, 95th percentile in brackets.

| Method | Open the photo | Features | Compare with 40 images | Features + compare |
|---|---|---|---|---|
| ORB, 500 points | 798 (1263) | 39 (50) | 239 (283) | 280 (319) |
| ORB, 1500 points | 774 (1356) | 45 (72) | 911 (955) | 962 (1017) |
| SIFT, 1500 points | 791 (1267) | 179 (224) | 2193 (2331) | 2379 (2576) |
| **DINOv2 Small** | 437 (514) | 269 (279) | **less than 1** | **270 (279)** |

The opening time does not depend on the method itself: for DINOv2 the photo is decoded at a reduced size, for ORB
and SIFT it is not.

Data to download for each reference image (calculated, not measured): about 20 KB for ORB with 500 points, 60 KB
with 1500 points, 1.5 KB for DINOv2 Small (384 numbers of 4 bytes). The model, 23 MB, is installed once.

## Discussion

DINOv2 Small is the best choice for the phone. On the new photos it accepts 9 artworks out of 14, against 4 for
SIFT and 3 for the best version of ORB, and it is also the fastest together with ORB at 500 points. Comparing two
images is a single dot product, so a larger catalogue adds almost no time.

The difference comes from what the methods compare. ORB and SIFT look for the same small details in both images and
work when the photo is taken from almost the same position as the reference. DINOv2 describes the whole image, so
it tolerates changes of angle, distance and light much better.

DINOv2 sends five of the new photos of known artworks to the edge. Four have the right artwork in first place, but
the result is not certain enough. The fifth shows the back of Santa Maria Maggiore, while the references only show
its front. Reference images from more viewpoints are therefore the first improvement to try. Lowering the threshold
is riskier: a church that is not in the catalogue, Sant'Eustachio, already reaches 0.633.

SIFT accepts two of those five photos (Moses and Santa Maria degli Angeli), so it could be a useful second check on
the edge.

## Thresholds used by the app

After this benchmark the group chose stricter provisional thresholds for the app: similarity 0.75 and margin 0.05. The
reason is a larger test by the edge developer, with more artworks close to each other, where the first thresholds
accepted too many photos of artworks missing from the catalogue. Effect on the photos of this benchmark:

| Similarity and margin | Accepted and right | Accepted but wrong |
|---|---|---|
| 0.65 and 0.10 (tables above) | 22 of 33 | 0 of 54 |
| 0.70 and 0.05 | 16 of 33 | 0 of 54 |
| **0.75 and 0.05 (app)** | **11 of 33** | **0 of 54** |

The phone recognizes fewer artworks by itself, but a rejected photo can still be recognized by the edge, while a wrong
artwork accepted by the phone is never corrected.

## Limitations

- **Small dataset.** The results show a clear difference between the methods, but they are not precise estimates:
  no error on 20 photos of other places does not mean that errors are impossible.
- **Different cameras.** The photos were not taken with the test phone, and most of them are HEIC files. Accuracy
  and opening time must be checked again with the JPEG photos taken by the app.
- **No GPS filter.** Every photo is compared with all 20 artworks. In the app only the nearby ones are candidates,
  which should make the choice easier.
- **New photos needed for the final evaluation.** If the `new` photos are used to change rules or references, they
  can no longer measure the result fairly.

## Reproduce the tables

`python3 benchmark/summarize.py` reads `results.csv` (output of `MethodBenchmarkTest`) and `photos.csv` (right
artwork of each photo). The photos are not in the repository.
