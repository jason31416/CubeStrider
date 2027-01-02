package dev.cubestrider;

import org.bukkit.Location;
import org.bukkit.util.Vector;

/** The marker and crossing test share the same oriented disc in lane coordinates. */
final class GlideRing {
    final Location center;
    final double radius;
    private final Vector normal, right, up;

    GlideRing(Location center,double radius,Vector direction) {
        this.center=center;
        this.radius=radius;
        double length=Math.hypot(Math.hypot(direction.getX(),direction.getZ()),direction.getY());
        normal=new Vector(direction.getX()/length,direction.getY()/length,direction.getZ()/length);
        Vector axis=Math.abs(normal.getY())<.99 ? new Vector(0,1,0) : new Vector(1,0,0);
        right=axis.crossProduct(normal).normalize();
        up=normal.clone().crossProduct(right);
    }

    Location point(double angle) {
        return center.clone().add(right.clone().multiply(radius*Math.cos(angle)))
                .add(up.clone().multiply(radius*Math.sin(angle)));
    }

    // Only count a forward crossing, including a sample ending precisely on the plane.
    double crossing(Location from,Location to) {
        if(from.getWorld()!=center.getWorld() || to.getWorld()!=center.getWorld()) return -1;
        Vector offset=from.toVector().subtract(center.toVector());
        Vector end=to.toVector().subtract(center.toVector());
        double before=offset.dot(normal), after=end.dot(normal);
        if(before>=0 || after<0) return -1;
        double fraction=-before/(after-before);
        Vector intersection=offset.multiply(1-fraction).add(end.multiply(fraction));
        return intersection.lengthSquared()<=radius*radius ? fraction : -1;
    }
}
