package com.inventory.product.domain.repository;

import com.inventory.product.domain.model.CafeRecipe;
import java.util.Collection;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface CafeRecipeRepository extends MongoRepository<CafeRecipe, String> {

  List<CafeRecipe> findByShopId(String shopId);

  List<CafeRecipe> findByShopIdAndTargetIn(String shopId, Collection<String> targets);
}
