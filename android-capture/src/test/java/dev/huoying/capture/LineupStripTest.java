package dev.huoying.capture;

import java.nio.ByteBuffer;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LineupStripTest {
    private static final int W=1336,H=600,ROW=W*4+12;
    private final ByteBuffer plane=ByteBuffer.allocate(ROW*H+10).position(10);

    void fill(int x,int y,int width,int height,int color) {
        for (int j=y;j<y+height;j++) for (int i=x;i<x+width;i++)
            plane.putInt(10+ROW*j+4*i,color);
    }
    LineupStrip locate() { return LineupStrip.locate(plane,W,H,ROW,4); }

    @Test void acceptsOnlyCompleteUnobstructedCardsAndOwnsCopiedPixels() {
        fill(0,0,W,H,0x595959ff);
        assertNull(locate());
        fill(131,400,537,75,0x226699ff);
        fill(668,400,537,75,0xaa3311ff);
        for(int i=0;i<5;i++) fill(131+179*i+68,422,34,15,0xffffffff);
        assertNull(locate());
        fill(131+179*5+68,431,58,14,0xffffffff);
        fill(131+68,450,32,13,0xebbc17ff);
        var strip = locate();
        assertNotNull(strip);
        var sheet = strip.copy();
        assertArrayEquals(new boolean[]{true,false,false,false,false,false},sheet.versions());
        var matcher = new VersusNameMatcher(List.of());
        assertEquals(VersusNameMatcher.Result.UNKNOWN, matcher.read(plane,W,H,ROW,4,true,100,true));
        fill(640,435,64,70,0xffbb11ff);
        assertNull(locate());
        fill(0,0,W,H,0);
        assertTrue(java.util.Arrays.stream(sheet.pixels()).anyMatch(c -> c == 0xff000000));
        assertEquals(10,plane.position());
        assertNull(locate());
    }
}
