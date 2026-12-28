package io.github.nanamimanatsu.mceft;

import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;

/** Small, right-facing field silhouettes. Joint coordinates use the same ground line in every pose. */
final class StanceGlyph {
    static final int SIZE = 128, COUNT = 8;
    private static final Color LIGHT = new Color(0xe6e7df), FABRIC = new Color(0xd7dad3);
    private static final Color FAR = new Color(0xbec4bf), SHADE = new Color(0x939f9d);
    // Hip, front knee, back knee and rear ankle. As the stance lowers, the rear heel lifts
    // and the rear knee comes forward to the ground. Neither foot slides with the torso.
    private static final int[][] JOINTS = {
            {62,124, 105,121, 71,161, 32,150},
            {61,118, 104,119, 68,155, 33,150},
            {61,112, 103,117, 65,148, 35,150},
            {62,106, 102,116, 62,142, 37,151},
            {64,100, 100,117, 60,136, 39,152},
            {66, 95,  98,118, 59,130, 40,154},
            {68, 90,  96,119, 58,125, 41,156}
    };

    static BufferedImage atlas() {
        var atlas = new BufferedImage(SIZE * COUNT, SIZE, BufferedImage.TYPE_INT_ARGB);
        var g = atlas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            for (int i = 0; i < COUNT; i++) {
                var tile = new BufferedImage(SIZE * 3, SIZE * 3, BufferedImage.TYPE_INT_ARGB);
                var pen = tile.createGraphics();
                try {
                    pen.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    pen.scale(tile.getWidth() / 180d, tile.getHeight() / 180d);
                    var figure = new StanceGlyph(pen);
                    if (i == 7) figure.prone();
                    else figure.ready(i);
                } finally {
                    pen.dispose();
                }
                g.setComposite(AlphaComposite.SrcOver.derive(.93f));
                g.drawImage(tile, i * SIZE, 0, SIZE, SIZE, null);
                // A thin, offset shadow keeps the shape legible in front of sunlit walls.
                var shade = tile.createGraphics();
                try {
                    shade.setComposite(AlphaComposite.SrcIn);
                    shade.setColor(new Color(0x071012));
                    shade.fillRect(0, 0, tile.getWidth(), tile.getHeight());
                } finally {
                    shade.dispose();
                }
                g.setComposite(AlphaComposite.DstOver.derive(.68f));
                g.drawImage(tile, i * SIZE + 2, 2, SIZE, SIZE, null);
            }
        } finally {
            g.dispose();
        }
        return atlas;
    }

    private final Graphics2D g;

    private StanceGlyph(Graphics2D g) { this.g = g; }

    private void fill(Color ink, int... points) {
        var path = new Path2D.Float();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        path.closePath();
        g.setColor(ink);
        g.fill(path);
    }

    private void leg(boolean front, int x, int y, int knee, int joint, int heel, int ankle) {
        var initial = g.getTransform();
        var cloth = front ? LIGHT : FAR;
        var fold = front ? FABRIC : SHADE;
        g.translate(heel, ankle);
        if (!front) g.rotate(Math.max(0, (joint - 125) * .035));
        fill(cloth, -7,-9, 7,-8, 7,3, 11,7, 16,9, 17,13, 15,15, 3,15, -1,13, -2,15, -8,15, -9,10);
        fill(fold, -8,11, 16,11, 16,14, 4,14, -1,12, -2,14, -8,14);
        g.setTransform(initial);

        g.translate(knee, joint);
        g.rotate(Math.atan2(knee - heel, ankle - joint));
        g.scale(1, Math.hypot(knee - heel, ankle - joint) / 38);
        fill(cloth, -9,-3, 8,-4, 9,4, 7,9, 9,13, 8,17, 6,28, 8,30, 6,37,
                -7,37, -8,32, -6,30, -10,22, -12,16, -11,11, -8,7);
        fill(fold, -9,25, 6,30, -6,29);
        g.setTransform(initial);

        g.translate(x, y);
        g.rotate(Math.atan2(x - knee, joint - y));
        g.scale(1, Math.hypot(knee - x, joint - y) / 40);
        fill(cloth, -12,-6, 9,-10, 13,-3, 11,7, 12,11, 11,19, 8,32, 10,36, 8,44,
                4,48, -6,47, -9,42, -9,36, -11,26, -14,23, -14,12, -12,11);
        fill(fold, -14,12, 2,14, -1,18, -14,17);
        fill(fold, -8,35, 9,33, 6,36, -6,38);
        g.setTransform(initial);
    }

    private void ready(int index) {
        int[] q = JOINTS[index];
        int x = q[0], y = q[1];
        leg(false, x - 6, y - 2, q[4], q[5], q[6], q[7]);
        leg(true, x + 4, y, q[2], q[3], 105, 156);
        g.translate(x, y);
        g.rotate(-.105 + (6 - index) * .021);
        // Rucksack, straps, belt pouches, sloping shoulders and collar.
        fill(FAR, -24,-13, -24,-22, -21,-24, -20,-36, -21,-38, -20,-45, -16,-46, -15,-53,
                -11,-57, -3,-57, 5,-53, -4,-11, -14,-8);
        fill(FABRIC, -18,-46, -17,-51, -15,-52, -15,-57, -13,-63, -12,-60, -15,-44);
        fill(SHADE, -19,-43, -8,-44, -16,-40, -19,-34);
        fill(SHADE, -18,-12, -4,-52, 1,-46, -11,-10);
        fill(FABRIC, -15,1, -17,-8, -14,-10, -12,-22, -10,-23, -6,-45, -1,-53,
                8,-57, 14,-64, 25,-61, 24,-50, 32,-41, 28,-29, 25,-28, 23,-14,
                19,-14, 15,-4, 11,1, 1,4, -7,6);
        fill(FAR, -12,-14, 15,-8, 13,-4, -13,-8);
        fill(LIGHT, -12,-12, 0,-10, -2,2, -13,1);
        fill(FAR, -12,-12, 0,-10, -1,-7, -12,-8);
        // Supporting arm crosses behind the trigger hand.
        fill(FAR, 19,-49, 27,-47, 41,-34, 57,-44, 62,-38, 50,-29, 41,-25, 35,-26, 18,-36);
        helmet(21, -68);
        g.translate(16, -50);
        g.rotate(.145 - (6 - index) * .028);
        rifle();
        fill(LIGHT, 41,1, 46,0, 49,3, 47,8, 41,10, 37,7);
        fill(SHADE, -11,-4, -3,-6, 6,10, 19,5, 24,10, 5,23, -6,23, -10,15);
        fill(LIGHT, -12,-1, -8,-5, -2,-6, 4,-3, 5,6, 3,9, 6,12, 15,7,
                18,3, 25,3, 26,9, 20,12, 17,16, 7,20, -1,21, -6,19, -7,15, -10,12, -9,8);
        fill(FAR, -8,7, 3,4, 2,7, -7,10);
    }

    private void helmet(int x, int y) {
        var initial = g.getTransform();
        g.translate(x,y);
        fill(FABRIC, -9,1, -6,-6, 10,-6, 12,1, 15,5, 12,6, 11,12, 6,13, 3,11, -1,15, -8,9);
        fill(SHADE, -6,0, 11,-1, 12,3, 5,5, 2,3, -1,9, -7,9);
        fill(LIGHT, -13,2, -13,-5, -9,-10, -5,-12, 2,-13, 8,-11, 12,-6,
                12,-4, 15,-5, 16,0, 2,0, -1,3, -1,7, -7,8, -10,4, -14,4);
        g.setTransform(initial);
    }

    private void rifle() {
        fill(FABRIC, 0,-3, 12,-3, 14,-5, 59,-5, 59,-9, 61,-9, 62,-4, 78,-4,
                78,-5, 86,-5, 86,1, 78,1, 78,0, 58,0, 57,2, 31,2, 27,5, 15,4, 9,1, 1,5);
        fill(LIGHT, 15,-5, 16,-10, 26,-10, 29,-7, 29,-4);
        fill(FABRIC, 25,1, 34,1, 35,8, 39,15, 31,18, 27,12);
    }

    private void prone() {
        fill(FAR, 5,151, 9,143, 15,145, 17,151, 28,152, 43,150, 56,145, 68,145, 82,151, 88,164,
                48,159, 31,162, 17,158, 11,160);
        fill(LIGHT, 9,154, 15,153, 20,160, 30,159, 36,156, 48,158, 57,152, 77,152,
                85,167, 64,167, 57,169, 44,166, 40,168, 28,169, 20,168, 16,171, 10,170);
        fill(FABRIC, 59,152, 66,146, 73,147, 78,139, 105,136, 111,141, 119,137, 126,141,
                119,158, 93,166, 80,165, 75,161, 63,164);
        fill(FAR, 75,141, 77,133, 80,132, 81,129, 88,129, 90,127, 102,126, 108,131, 109,138, 95,139);
        fill(SHADE, 80,142, 107,138, 92,143);
        fill(FAR, 101,149, 134,150, 145,159, 155,149, 161,151, 150,166, 135,166, 127,157);
        helmet(123,132);
        g.translate(112,147);
        g.scale(.72, .8);
        rifle();
        fill(LIGHT, -18,-3, -7,-6, 1,-3, 15,12, 32,2, 43,1, 45,8, 35,11, 19,27,
                10,29, -1,22, -17,9);
    }
}
