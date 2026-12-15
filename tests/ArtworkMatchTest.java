package ca.qp.afterimage;

public final class ArtworkMatchTest {
  public static void main(String[] args) {
    String artist = ArtworkMatch.artist("Paolo Veronese (Paolo Caliari)");
    assert ArtworkMatch.eligible(artist, "Paolo Veronese", "", "Drawings");
    assert ArtworkMatch.eligible(artist, "Paolo Veronese\nItalian, 1528–1588", "", "Paintings");
    assert !ArtworkMatch.eligible(artist, "Paolo Veronese", "Style of", "Paintings");
    assert !ArtworkMatch.eligible(artist, "Paolo Veronese", "", "Jewelry");
    assert !ArtworkMatch.sameArtist(artist, "Paolo Veronese II");
    assert !ArtworkMatch.sameArtist("anonymous", "Anonymous");
    assert !ArtworkMatch.sameArtist("unknown artist", "Unknown artist");
    assert !ArtworkMatch.sameArtist("", "");
    System.out.println("Passed artist matching and attribution filters.");
  }
}
