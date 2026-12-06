package ac.trapaholics.rave;

final class Range {
    private Range() {
    }

    static boolean hears(boolean listening, boolean venueChunkSent, double distanceSq, double radius, double exitMargin) {
        if (!venueChunkSent) {
            return false;
        }
        double limit = listening ? radius + exitMargin : radius;
        return distanceSq <= limit * limit;
    }
}
