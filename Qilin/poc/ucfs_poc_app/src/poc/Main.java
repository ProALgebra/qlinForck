package poc;

public class Main {
    public static void main(String[] args) {
        Node a = new Node();
        Node b = new Node();
        a.f = b;

        Node c = a.f;
        Node d = c;

        // Make sure variables are kept "used" in the IR
        if (d == null) {
            System.out.println(a);
        }
    }
}

