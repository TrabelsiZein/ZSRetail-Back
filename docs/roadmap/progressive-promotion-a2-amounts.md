# Topic 3, A2: every amount that changed

The proof of step A2 (`progressive-promotion.md`, section 2; `../modules/promotion.md`, "The member's or the convention's price
against a buy N, get M free"). The tool `PromotionDrawnAnswersRecorder` (store tests) wrote every answer of the engine on its two
recorded data sets and its 2,000 drawn worlds, before A2 (commit `37793baf`, A1) and with A2; the two files were compared entry
by entry on 2026-12-25.

- **Without a member and without a card**: 82,744 entries (carts, lines, explanations, promo codes, query counts), all the same;
  the queries 383,794 before and after.
- **The two recorded data sets** (the engine's reference answers, with and without a convention): 351 entries, all the same.
- **With a member, a card or both**: 8,436 carts. **320 pay less, none pays more**; 60,210.790 less in all, from
  0.292 to 1,283.772 a cart. They are the 320 rows below, in 111 worlds
  (a world's cart is priced with a member, with a card, with both, and again with its promo codes).
- Inside a cart that pays less, a line may pay more: the free piece of the "buy N, get M free" goes to another line, or is no
  longer given, once lines left the offer. The cart's total is what is compared.

**The tests whose expected amount changed** (three, each one a line that a "buy N, get M free" kept before, with a promotion
reserved to the member or to the card at 50 %):

| Test | Before | With A2 |
|---|---|---|
| `PromotionConventionRunsTest.freeGroupKept` | 80 | 55 |
| `PromotionMemberRunsTest.freePiecesKept` | 200 | 150 |
| `ItemDiscountPricingTest.memberAfterTheOffer` (3 pieces at 100, "2+1", members' 50 %, the item's 20 %) | 200 | 150 |

Amounts VAT included. The worlds are drawn by their number (the seed): `-Dengine.record=<file> -Dengine.record.worlds=<n>`
writes them again.

| World | Ticket | Lines | Before | With A2 | Less |
|---|---|---|---|---|---|
| 23 | card, promo codes | 6 | 774.050 | 620.875 | 153.175 |
| 23 | card and member, promo codes | 6 | 774.050 | 620.875 | 153.175 |
| 23 | card and member | 6 | 820.800 | 634.840 | 185.960 |
| 23 | card | 6 | 820.800 | 634.840 | 185.960 |
| 27 | card and member, promo codes | 6 | 849.288 | 773.426 | 75.862 |
| 27 | card and member | 6 | 855.833 | 830.546 | 25.287 |
| 27 | member, promo codes | 6 | 995.738 | 919.876 | 75.862 |
| 27 | member | 6 | 1002.283 | 976.996 | 25.287 |
| 39 | card, promo codes | 6 | 741.550 | 714.180 | 27.370 |
| 39 | card and member, promo codes | 6 | 741.550 | 714.180 | 27.370 |
| 39 | member, promo codes | 6 | 741.550 | 737.980 | 3.570 |
| 45 | card and member | 6 | 940.929 | 902.929 | 38.000 |
| 45 | card | 6 | 940.929 | 902.929 | 38.000 |
| 55 | card, promo codes | 4 | 413.832 | 340.957 | 72.875 |
| 55 | card and member, promo codes | 4 | 413.832 | 340.957 | 72.875 |
| 55 | card and member | 4 | 493.457 | 433.957 | 59.500 |
| 55 | card | 4 | 493.457 | 433.957 | 59.500 |
| 60 | card and member | 7 | 607.664 | 573.392 | 34.272 |
| 60 | member | 7 | 607.664 | 573.392 | 34.272 |
| 74 | card and member | 5 | 429.054 | 416.945 | 12.109 |
| 74 | card | 5 | 429.054 | 416.945 | 12.109 |
| 81 | card, promo codes | 7 | 1326.361 | 1181.791 | 144.570 |
| 81 | card and member, promo codes | 7 | 1326.361 | 1181.791 | 144.570 |
| 135 | card and member, promo codes | 5 | 571.200 | 0.000 | 571.200 |
| 135 | card and member | 5 | 571.200 | 0.000 | 571.200 |
| 135 | member, promo codes | 5 | 571.200 | 0.000 | 571.200 |
| 135 | member | 5 | 571.200 | 0.000 | 571.200 |
| 136 | card, promo codes | 19 | 4034.784 | 3887.023 | 147.761 |
| 136 | card and member, promo codes | 19 | 3971.259 | 3813.498 | 157.761 |
| 136 | card and member | 19 | 4261.159 | 4235.106 | 26.053 |
| 136 | member, promo codes | 19 | 4261.159 | 4235.106 | 26.053 |
| 136 | member | 19 | 4261.159 | 4235.106 | 26.053 |
| 144 | card and member | 13 | 532.810 | 525.060 | 7.750 |
| 144 | member | 13 | 532.810 | 525.060 | 7.750 |
| 157 | card and member, promo codes | 5 | 1165.695 | 987.195 | 178.500 |
| 157 | card and member | 5 | 1165.695 | 987.195 | 178.500 |
| 157 | member, promo codes | 5 | 1165.695 | 987.195 | 178.500 |
| 157 | member | 5 | 1165.695 | 987.195 | 178.500 |
| 195 | card and member | 7 | 1047.269 | 1041.019 | 6.250 |
| 195 | member | 7 | 1047.269 | 1041.019 | 6.250 |
| 196 | card and member, promo codes | 5 | 1342.188 | 183.138 | 1159.050 |
| 196 | member, promo codes | 5 | 1342.188 | 183.138 | 1159.050 |
| 260 | card and member | 6 | 1000.100 | 921.200 | 78.900 |
| 260 | member | 6 | 1000.100 | 921.200 | 78.900 |
| 264 | card and member | 12 | 3838.047 | 3671.327 | 166.720 |
| 264 | member | 12 | 3838.047 | 3671.327 | 166.720 |
| 266 | card and member | 7 | 1035.000 | 977.800 | 57.200 |
| 266 | card | 7 | 1035.000 | 977.800 | 57.200 |
| 284 | card, promo codes | 7 | 1096.782 | 976.950 | 119.832 |
| 284 | card and member, promo codes | 7 | 1096.782 | 976.950 | 119.832 |
| 284 | card and member | 7 | 1121.407 | 1001.575 | 119.832 |
| 284 | card | 7 | 1121.407 | 1001.575 | 119.832 |
| 285 | card and member, promo codes | 7 | 1283.772 | 0.000 | 1283.772 |
| 285 | member, promo codes | 7 | 1283.772 | 0.000 | 1283.772 |
| 298 | card and member | 6 | 991.350 | 894.223 | 97.127 |
| 298 | card | 6 | 991.350 | 974.473 | 16.877 |
| 346 | card and member | 8 | 1695.981 | 1220.706 | 475.275 |
| 346 | member | 8 | 1695.981 | 1220.706 | 475.275 |
| 347 | card, promo codes | 6 | 1591.716 | 437.400 | 1154.316 |
| 347 | card and member, promo codes | 6 | 1591.716 | 437.400 | 1154.316 |
| 347 | card and member | 6 | 1591.716 | 437.400 | 1154.316 |
| 347 | card | 6 | 1591.716 | 437.400 | 1154.316 |
| 362 | card, promo codes | 7 | 1716.371 | 1350.279 | 366.092 |
| 362 | card and member, promo codes | 7 | 1716.371 | 1350.279 | 366.092 |
| 362 | card and member | 7 | 1732.571 | 1371.239 | 361.332 |
| 362 | card | 7 | 1732.571 | 1371.239 | 361.332 |
| 366 | card and member | 6 | 1429.983 | 1387.183 | 42.800 |
| 366 | card | 6 | 1429.983 | 1387.183 | 42.800 |
| 396 | card and member | 7 | 778.625 | 728.625 | 50.000 |
| 396 | member | 7 | 778.625 | 728.625 | 50.000 |
| 403 | card and member | 9 | 1841.892 | 1727.722 | 114.170 |
| 403 | member | 9 | 1841.892 | 1727.722 | 114.170 |
| 424 | card, promo codes | 15 | 641.327 | 619.014 | 22.313 |
| 424 | card and member, promo codes | 15 | 641.327 | 619.014 | 22.313 |
| 424 | card and member | 15 | 851.197 | 828.884 | 22.313 |
| 424 | card | 15 | 851.197 | 828.884 | 22.313 |
| 432 | card and member, promo codes | 20 | 4165.800 | 4157.878 | 7.922 |
| 432 | card and member | 20 | 4190.600 | 4182.678 | 7.922 |
| 432 | member, promo codes | 20 | 4165.800 | 4157.878 | 7.922 |
| 432 | member | 20 | 4190.600 | 4182.678 | 7.922 |
| 437 | card and member, promo codes | 8 | 2210.581 | 2130.881 | 79.700 |
| 437 | card and member | 8 | 2210.581 | 2130.881 | 79.700 |
| 437 | member, promo codes | 8 | 2210.581 | 2130.881 | 79.700 |
| 437 | member | 8 | 2210.581 | 2130.881 | 79.700 |
| 438 | card and member | 7 | 836.556 | 318.768 | 517.788 |
| 438 | card | 7 | 991.116 | 864.699 | 126.417 |
| 438 | member | 7 | 836.556 | 318.768 | 517.788 |
| 447 | card, promo codes | 8 | 794.723 | 660.723 | 134.000 |
| 447 | card and member, promo codes | 8 | 794.723 | 660.723 | 134.000 |
| 447 | card and member | 8 | 794.723 | 660.723 | 134.000 |
| 447 | card | 8 | 794.723 | 660.723 | 134.000 |
| 480 | card and member | 24 | 4014.464 | 3914.114 | 100.350 |
| 480 | member | 24 | 4014.464 | 3914.114 | 100.350 |
| 486 | card, promo codes | 7 | 1026.469 | 991.719 | 34.750 |
| 486 | card and member, promo codes | 7 | 1026.469 | 991.719 | 34.750 |
| 515 | card and member | 7 | 943.790 | 910.851 | 32.939 |
| 515 | member | 7 | 943.790 | 910.851 | 32.939 |
| 530 | card and member | 5 | 1117.757 | 1094.382 | 23.375 |
| 530 | card | 5 | 1125.082 | 1094.382 | 30.700 |
| 533 | card and member | 6 | 1400.060 | 1009.800 | 390.260 |
| 533 | card | 6 | 1400.060 | 1009.800 | 390.260 |
| 560 | card and member | 20 | 2084.338 | 2056.738 | 27.600 |
| 560 | member | 20 | 2084.338 | 2056.738 | 27.600 |
| 576 | card, promo codes | 23 | 3540.803 | 3456.223 | 84.580 |
| 576 | card and member, promo codes | 23 | 3540.803 | 3456.223 | 84.580 |
| 582 | card and member | 7 | 2192.521 | 2188.521 | 4.000 |
| 582 | member | 7 | 2192.521 | 2188.521 | 4.000 |
| 612 | card, promo codes | 5 | 871.393 | 229.507 | 641.886 |
| 612 | card and member, promo codes | 5 | 871.393 | 229.507 | 641.886 |
| 612 | card and member | 5 | 871.393 | 229.507 | 641.886 |
| 612 | card | 5 | 871.393 | 229.507 | 641.886 |
| 617 | card and member | 5 | 1033.850 | 912.298 | 121.552 |
| 617 | card | 5 | 1033.850 | 912.298 | 121.552 |
| 643 | card, promo codes | 8 | 748.594 | 730.698 | 17.896 |
| 643 | card and member, promo codes | 8 | 748.594 | 730.698 | 17.896 |
| 643 | card and member | 8 | 748.594 | 730.698 | 17.896 |
| 643 | card | 8 | 748.594 | 730.698 | 17.896 |
| 651 | card, promo codes | 6 | 703.750 | 502.150 | 201.600 |
| 651 | card and member, promo codes | 6 | 682.200 | 159.600 | 522.600 |
| 651 | card and member | 6 | 682.200 | 227.200 | 455.000 |
| 651 | member, promo codes | 6 | 682.200 | 227.200 | 455.000 |
| 651 | member | 6 | 682.200 | 227.200 | 455.000 |
| 658 | card and member | 7 | 1815.272 | 1809.922 | 5.350 |
| 658 | card | 7 | 1815.272 | 1809.922 | 5.350 |
| 671 | card and member | 6 | 1321.007 | 1260.763 | 60.244 |
| 671 | member | 6 | 1321.007 | 1260.763 | 60.244 |
| 727 | card, promo codes | 4 | 191.583 | 138.033 | 53.550 |
| 727 | card and member, promo codes | 4 | 191.583 | 138.033 | 53.550 |
| 734 | card and member, promo codes | 6 | 1115.808 | 714.000 | 401.808 |
| 734 | card and member | 6 | 1115.808 | 714.000 | 401.808 |
| 734 | member, promo codes | 6 | 1115.808 | 714.000 | 401.808 |
| 734 | member | 6 | 1115.808 | 714.000 | 401.808 |
| 743 | card and member | 7 | 611.484 | 555.401 | 56.083 |
| 743 | member | 7 | 611.484 | 555.401 | 56.083 |
| 784 | card and member | 16 | 2990.940 | 2802.253 | 188.687 |
| 784 | member | 16 | 2990.940 | 2802.253 | 188.687 |
| 800 | card and member | 18 | 2872.342 | 2850.342 | 22.000 |
| 800 | card | 18 | 2872.342 | 2850.342 | 22.000 |
| 810 | card, promo codes | 4 | 506.500 | 497.100 | 9.400 |
| 810 | card and member, promo codes | 4 | 506.500 | 497.100 | 9.400 |
| 820 | card, promo codes | 4 | 669.116 | 647.696 | 21.420 |
| 820 | card and member, promo codes | 4 | 669.116 | 647.696 | 21.420 |
| 820 | card and member | 4 | 669.116 | 647.696 | 21.420 |
| 820 | card | 4 | 669.116 | 647.696 | 21.420 |
| 842 | card and member, promo codes | 6 | 1157.745 | 867.983 | 289.762 |
| 842 | member, promo codes | 6 | 1157.745 | 867.983 | 289.762 |
| 900 | card, promo codes | 6 | 239.600 | 219.600 | 20.000 |
| 900 | card and member, promo codes | 6 | 239.600 | 219.600 | 20.000 |
| 900 | card and member | 6 | 239.600 | 219.600 | 20.000 |
| 900 | card | 6 | 239.600 | 219.600 | 20.000 |
| 909 | card and member | 8 | 974.000 | 783.095 | 190.905 |
| 909 | card | 8 | 974.000 | 783.095 | 190.905 |
| 918 | card and member, promo codes | 8 | 1005.390 | 996.190 | 9.200 |
| 918 | member, promo codes | 8 | 1005.390 | 996.190 | 9.200 |
| 925 | card and member, promo codes | 6 | 476.137 | 380.937 | 95.200 |
| 925 | card and member | 6 | 476.137 | 380.937 | 95.200 |
| 925 | member, promo codes | 6 | 476.137 | 380.937 | 95.200 |
| 925 | member | 6 | 476.137 | 380.937 | 95.200 |
| 927 | card and member | 7 | 1251.200 | 819.500 | 431.700 |
| 927 | card | 7 | 1251.200 | 819.500 | 431.700 |
| 960 | card and member | 23 | 5219.747 | 5215.467 | 4.280 |
| 960 | card | 23 | 5219.747 | 5215.467 | 4.280 |
| 968 | card and member | 13 | 2897.288 | 2711.158 | 186.130 |
| 968 | member | 13 | 2897.288 | 2711.158 | 186.130 |
| 1004 | card and member, promo codes | 6 | 742.826 | 678.626 | 64.200 |
| 1004 | member, promo codes | 6 | 768.506 | 704.306 | 64.200 |
| 1017 | card and member, promo codes | 5 | 175.192 | 160.317 | 14.875 |
| 1017 | card and member | 5 | 175.192 | 160.317 | 14.875 |
| 1017 | member, promo codes | 5 | 175.192 | 160.317 | 14.875 |
| 1017 | member | 5 | 175.192 | 160.317 | 14.875 |
| 1020 | card, promo codes | 7 | 973.920 | 919.980 | 53.940 |
| 1020 | card and member, promo codes | 7 | 973.920 | 919.980 | 53.940 |
| 1020 | card and member | 7 | 981.420 | 927.480 | 53.940 |
| 1020 | card | 7 | 981.420 | 927.480 | 53.940 |
| 1034 | card and member | 8 | 715.770 | 672.970 | 42.800 |
| 1034 | card | 8 | 715.770 | 672.970 | 42.800 |
| 1051 | card and member, promo codes | 7 | 2757.071 | 2637.655 | 119.416 |
| 1051 | member, promo codes | 7 | 2757.071 | 2637.655 | 119.416 |
| 1060 | card, promo codes | 7 | 1044.752 | 1014.752 | 30.000 |
| 1060 | card and member, promo codes | 7 | 1044.752 | 1014.752 | 30.000 |
| 1060 | card and member | 7 | 1044.752 | 1014.752 | 30.000 |
| 1060 | card | 7 | 1044.752 | 1014.752 | 30.000 |
| 1066 | card, promo codes | 5 | 372.300 | 265.200 | 107.100 |
| 1066 | card and member, promo codes | 5 | 372.300 | 265.200 | 107.100 |
| 1066 | card and member | 5 | 419.900 | 312.800 | 107.100 |
| 1066 | card | 5 | 419.900 | 312.800 | 107.100 |
| 1069 | card, promo codes | 6 | 182.206 | 14.000 | 168.206 |
| 1069 | card and member, promo codes | 6 | 182.206 | 0.000 | 182.206 |
| 1069 | card and member | 6 | 309.192 | 181.667 | 127.525 |
| 1069 | member, promo codes | 6 | 248.206 | 141.611 | 106.595 |
| 1069 | member | 6 | 313.192 | 181.667 | 131.525 |
| 1080 | card and member | 17 | 2747.422 | 2536.919 | 210.503 |
| 1080 | card | 17 | 2747.422 | 2536.919 | 210.503 |
| 1112 | card and member, promo codes | 16 | 1363.616 | 1363.324 | 0.292 |
| 1112 | member, promo codes | 16 | 1363.616 | 1363.324 | 0.292 |
| 1175 | card, promo codes | 6 | 863.586 | 161.700 | 701.886 |
| 1175 | card and member, promo codes | 6 | 863.586 | 161.700 | 701.886 |
| 1175 | card and member | 6 | 863.586 | 161.700 | 701.886 |
| 1175 | card | 6 | 863.586 | 161.700 | 701.886 |
| 1199 | card, promo codes | 5 | 660.200 | 606.960 | 53.240 |
| 1199 | card and member, promo codes | 5 | 660.200 | 606.960 | 53.240 |
| 1199 | card and member | 5 | 660.200 | 606.960 | 53.240 |
| 1199 | card | 5 | 660.200 | 606.960 | 53.240 |
| 1212 | card and member, promo codes | 8 | 404.956 | 285.956 | 119.000 |
| 1212 | card and member | 8 | 404.956 | 285.956 | 119.000 |
| 1212 | member, promo codes | 8 | 404.956 | 285.956 | 119.000 |
| 1212 | member | 8 | 404.956 | 285.956 | 119.000 |
| 1224 | card and member | 13 | 1016.513 | 916.513 | 100.000 |
| 1224 | card | 13 | 1016.513 | 916.513 | 100.000 |
| 1226 | card and member, promo codes | 7 | 294.916 | 272.449 | 22.467 |
| 1226 | card and member | 7 | 304.436 | 281.969 | 22.467 |
| 1226 | member, promo codes | 7 | 304.436 | 281.969 | 22.467 |
| 1226 | member | 7 | 304.436 | 281.969 | 22.467 |
| 1276 | card, promo codes | 7 | 2339.022 | 2099.832 | 239.190 |
| 1276 | card and member, promo codes | 7 | 2339.022 | 2099.832 | 239.190 |
| 1283 | card, promo codes | 6 | 629.225 | 596.133 | 33.092 |
| 1283 | card and member, promo codes | 6 | 629.225 | 596.133 | 33.092 |
| 1304 | card and member | 14 | 2383.755 | 2334.965 | 48.790 |
| 1304 | member | 14 | 2383.755 | 2334.965 | 48.790 |
| 1313 | card and member | 7 | 416.465 | 323.520 | 92.945 |
| 1313 | member | 7 | 416.465 | 323.520 | 92.945 |
| 1327 | card and member | 4 | 176.918 | 147.064 | 29.854 |
| 1327 | member | 4 | 176.918 | 147.064 | 29.854 |
| 1346 | card and member | 5 | 1252.551 | 1247.639 | 4.912 |
| 1346 | card | 5 | 1252.551 | 1247.639 | 4.912 |
| 1356 | card and member | 6 | 516.860 | 454.860 | 62.000 |
| 1356 | card | 6 | 516.860 | 454.860 | 62.000 |
| 1360 | card and member, promo codes | 24 | 3278.244 | 2754.372 | 523.872 |
| 1360 | member, promo codes | 24 | 3278.244 | 2754.372 | 523.872 |
| 1372 | card and member | 7 | 460.249 | 420.444 | 39.805 |
| 1372 | card | 7 | 460.249 | 420.444 | 39.805 |
| 1384 | card and member | 19 | 3816.805 | 2743.664 | 1073.141 |
| 1384 | card | 19 | 3816.805 | 2743.664 | 1073.141 |
| 1384 | member | 19 | 4045.595 | 3928.811 | 116.784 |
| 1416 | card, promo codes | 11 | 831.000 | 474.000 | 357.000 |
| 1416 | card and member, promo codes | 11 | 831.000 | 474.000 | 357.000 |
| 1416 | card and member | 11 | 831.000 | 474.000 | 357.000 |
| 1416 | card | 11 | 831.000 | 474.000 | 357.000 |
| 1443 | card, promo codes | 5 | 880.110 | 708.750 | 171.360 |
| 1443 | card and member, promo codes | 5 | 880.110 | 708.750 | 171.360 |
| 1456 | card, promo codes | 16 | 3398.788 | 2562.548 | 836.240 |
| 1456 | card and member, promo codes | 16 | 3398.788 | 2562.548 | 836.240 |
| 1456 | card and member | 16 | 3398.788 | 2562.548 | 836.240 |
| 1456 | card | 16 | 3398.788 | 2562.548 | 836.240 |
| 1507 | card and member | 6 | 379.060 | 355.260 | 23.800 |
| 1507 | member | 6 | 379.060 | 355.260 | 23.800 |
| 1520 | card, promo codes | 9 | 1741.924 | 1462.034 | 279.890 |
| 1520 | card and member, promo codes | 9 | 1734.424 | 1454.534 | 279.890 |
| 1520 | card and member | 9 | 2189.929 | 2161.604 | 28.325 |
| 1520 | member, promo codes | 9 | 2189.929 | 2161.604 | 28.325 |
| 1520 | member | 9 | 2189.929 | 2161.604 | 28.325 |
| 1536 | card and member, promo codes | 23 | 3137.236 | 2913.971 | 223.265 |
| 1536 | card and member | 23 | 3137.236 | 2913.971 | 223.265 |
| 1536 | member, promo codes | 23 | 3137.236 | 2913.971 | 223.265 |
| 1536 | member | 23 | 3137.236 | 2913.971 | 223.265 |
| 1561 | card and member, promo codes | 5 | 202.472 | 194.347 | 8.125 |
| 1561 | card and member | 5 | 202.472 | 194.347 | 8.125 |
| 1561 | member, promo codes | 5 | 202.472 | 194.347 | 8.125 |
| 1561 | member | 5 | 202.472 | 194.347 | 8.125 |
| 1562 | card, promo codes | 4 | 2902.739 | 2838.011 | 64.728 |
| 1562 | card and member, promo codes | 4 | 2902.739 | 2838.011 | 64.728 |
| 1562 | card and member | 4 | 2902.739 | 2838.011 | 64.728 |
| 1562 | card | 4 | 2902.739 | 2838.011 | 64.728 |
| 1586 | card, promo codes | 7 | 986.525 | 686.525 | 300.000 |
| 1586 | card and member, promo codes | 7 | 517.600 | 67.600 | 450.000 |
| 1586 | member, promo codes | 7 | 517.600 | 258.000 | 259.600 |
| 1603 | card, promo codes | 6 | 545.098 | 515.028 | 30.070 |
| 1603 | card and member, promo codes | 6 | 545.098 | 515.028 | 30.070 |
| 1603 | card and member | 6 | 538.778 | 515.028 | 23.750 |
| 1603 | card | 6 | 538.778 | 515.028 | 23.750 |
| 1617 | card and member | 6 | 717.000 | 645.600 | 71.400 |
| 1617 | card | 6 | 717.000 | 645.600 | 71.400 |
| 1619 | card and member | 6 | 1454.656 | 1326.256 | 128.400 |
| 1619 | member | 6 | 1454.656 | 1326.256 | 128.400 |
| 1624 | card, promo codes | 15 | 2944.705 | 2785.835 | 158.870 |
| 1624 | card and member, promo codes | 15 | 2944.705 | 2785.835 | 158.870 |
| 1624 | card and member | 15 | 2839.367 | 2680.497 | 158.870 |
| 1624 | card | 15 | 2839.367 | 2680.497 | 158.870 |
| 1628 | card and member | 5 | 420.363 | 276.983 | 143.380 |
| 1628 | card | 5 | 420.363 | 276.983 | 143.380 |
| 1654 | card, promo codes | 5 | 1138.241 | 121.761 | 1016.480 |
| 1654 | card and member, promo codes | 5 | 1138.241 | 121.761 | 1016.480 |
| 1681 | card, promo codes | 4 | 395.520 | 321.940 | 73.580 |
| 1681 | card and member, promo codes | 4 | 395.520 | 251.155 | 144.365 |
| 1681 | card and member | 4 | 395.520 | 251.155 | 144.365 |
| 1681 | member, promo codes | 4 | 395.520 | 251.155 | 144.365 |
| 1681 | member | 4 | 395.520 | 251.155 | 144.365 |
| 1751 | card and member | 6 | 233.533 | 205.013 | 28.520 |
| 1751 | card | 6 | 278.158 | 256.183 | 21.975 |
| 1751 | member | 6 | 233.533 | 205.013 | 28.520 |
| 1766 | card, promo codes | 7 | 674.000 | 540.125 | 133.875 |
| 1766 | card and member, promo codes | 7 | 674.000 | 540.125 | 133.875 |
| 1769 | card and member, promo codes | 7 | 1341.145 | 1314.395 | 26.750 |
| 1769 | card and member | 7 | 1341.145 | 1314.395 | 26.750 |
| 1769 | member, promo codes | 7 | 1341.145 | 1314.395 | 26.750 |
| 1769 | member | 7 | 1341.145 | 1314.395 | 26.750 |
| 1833 | card and member, promo codes | 7 | 235.650 | 135.300 | 100.350 |
| 1833 | card and member | 7 | 235.650 | 135.300 | 100.350 |
| 1833 | member, promo codes | 7 | 235.650 | 135.300 | 100.350 |
| 1833 | member | 7 | 235.650 | 135.300 | 100.350 |
| 1840 | card and member | 24 | 3670.760 | 3127.455 | 543.305 |
| 1840 | member | 24 | 3670.760 | 3127.455 | 543.305 |
| 1876 | card, promo codes | 6 | 455.800 | 358.000 | 97.800 |
| 1876 | card and member, promo codes | 6 | 455.800 | 358.000 | 97.800 |
| 1876 | card and member | 6 | 455.800 | 358.000 | 97.800 |
| 1876 | card | 6 | 455.800 | 358.000 | 97.800 |
| 1913 | card, promo codes | 5 | 300.000 | 238.000 | 62.000 |
| 1913 | card and member, promo codes | 5 | 300.000 | 238.000 | 62.000 |
| 1918 | card and member, promo codes | 6 | 843.517 | 692.387 | 151.130 |
| 1918 | card and member | 6 | 843.517 | 692.387 | 151.130 |
| 1918 | member, promo codes | 6 | 843.517 | 692.387 | 151.130 |
| 1918 | member | 6 | 843.517 | 692.387 | 151.130 |
| 1976 | card, promo codes | 15 | 2631.668 | 2494.962 | 136.706 |
| 1976 | card and member, promo codes | 15 | 2104.261 | 1630.801 | 473.460 |
| 1976 | card and member | 15 | 2070.021 | 1596.561 | 473.460 |
| 1976 | card | 15 | 2717.268 | 2580.562 | 136.706 |
| 1976 | member, promo codes | 15 | 2104.261 | 1665.682 | 438.579 |
| 1976 | member | 15 | 2070.021 | 1631.442 | 438.579 |
| 1996 | card, promo codes | 5 | 1354.926 | 1329.926 | 25.000 |
| 1996 | card and member, promo codes | 5 | 1354.926 | 1329.926 | 25.000 |
