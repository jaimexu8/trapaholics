package ac.trapaholics.rave.show;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ColorsTest {
    @Test
    void lerpBlendsEachChannel() {
        assertEquals(0x000000, Colors.lerp(0x000000, 0xFF8040, 0));
        assertEquals(0x804020, Colors.lerp(0x000000, 0xFF8040, 0.5));
        assertEquals(0xFF8040, Colors.lerp(0x000000, 0xFF8040, 1));
        assertEquals(0x7F7F7F, Colors.lerp(0xFFFFFF, 0x000000, 0.502));
    }

    @Test
    void lerpClampsOutsideTheFade() {
        assertEquals(0x112233, Colors.lerp(0x112233, 0xAABBCC, -3));
        assertEquals(0xAABBCC, Colors.lerp(0x112233, 0xAABBCC, 7));
    }
}
